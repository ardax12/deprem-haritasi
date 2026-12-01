package com.ag.deprem.service;

import com.ag.deprem.config.CacheConfig;
import com.ag.deprem.model.dto.FeltReportRequestDto;
import com.ag.deprem.model.dto.FeltReportSummaryDto;
import com.ag.deprem.model.dto.ProvinceFeltStatDto;
import com.ag.deprem.model.entity.EventMatch;
import com.ag.deprem.model.entity.FeltReport;
import com.ag.deprem.model.entity.SourceReport;
import com.ag.deprem.model.entity.SourceReportRevision;
import com.ag.deprem.repository.EventMatchRepository;
import com.ag.deprem.repository.FeltReportRepository;
import com.ag.deprem.repository.SourceReportRepository;
import com.ag.deprem.repository.SourceReportRevisionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class FeltReportService {

    private static final Logger log = LoggerFactory.getLogger(FeltReportService.class);
    private static final long MAX_HOURS_TO_REPORT = 48L;

    private static final String DEFAULT_SALT = "deprem-felt-salt-2026";

    private record CachedFeltAggregate(
            int totalReports,
            double averageIntensity,
            String intensityCategory,
            String dominantReaction,
            List<ProvinceFeltStatDto> reportsByProvince
    ) {}

    private final FeltReportRepository feltReportRepository;
    private final SourceReportRepository reportRepository;
    private final SourceReportRevisionRepository revisionRepository;
    private final EventMatchRepository matchRepository;
    private final CacheManager cacheManager;
    private final String ipSalt;

    @Autowired
    public FeltReportService(FeltReportRepository feltReportRepository,
                             SourceReportRepository reportRepository,
                             SourceReportRevisionRepository revisionRepository,
                             EventMatchRepository matchRepository,
                             CacheManager cacheManager,
                             @Value("${app.security.salt:deprem-felt-salt-2026}") String ipSalt,
                             @Value("${spring.datasource.url:jdbc:h2:}") String datasourceUrl) {
        this.feltReportRepository = feltReportRepository;
        this.reportRepository = reportRepository;
        this.revisionRepository = revisionRepository;
        this.matchRepository = matchRepository;
        this.cacheManager = cacheManager;
        String normalizedSalt = ipSalt != null ? ipSalt.trim() : "";
        boolean isH2Database = datasourceUrl == null
                || datasourceUrl.isBlank()
                || datasourceUrl.trim().toLowerCase(Locale.ROOT).startsWith("jdbc:h2:");
        if (!isH2Database && (normalizedSalt.isEmpty() || DEFAULT_SALT.equals(normalizedSalt))) {
            throw new IllegalStateException(
                    "APP_SECURITY_SALT must be explicitly configured to a strong non-default secret on non-H2 databases."
            );
        }
        this.ipSalt = !normalizedSalt.isEmpty() ? normalizedSalt : DEFAULT_SALT;
    }

    public FeltReportService(FeltReportRepository feltReportRepository,
                             SourceReportRepository reportRepository,
                             SourceReportRevisionRepository revisionRepository,
                             EventMatchRepository matchRepository,
                             String ipSalt) {
        this(feltReportRepository, reportRepository, revisionRepository, matchRepository, null, ipSalt, "jdbc:h2:mem:test");
    }

    @Transactional
    public FeltReportSummaryDto submitReport(String eventIdStr, FeltReportRequestDto request, String clientIp) {
        SourceReport report = reportRepository.findReportByIdString(eventIdStr)
                .orElseThrow(() -> new NoSuchElementException("Deprem bulunamadı: " + eventIdStr));

        // Verify time window (< 48 hours from occurrence)
        SourceReportRevision currentRev = resolveCurrentRevision(report);
        if (currentRev != null && currentRev.getOccurredAt() != null) {
            long hoursSince = Duration.between(currentRev.getOccurredAt(), Instant.now()).toHours();
            if (hoursSince > MAX_HOURS_TO_REPORT) {
                throw new IllegalStateException("Bu deprem için bildirim süresi (" + MAX_HOURS_TO_REPORT + " saat) sona ermiştir.");
            }
        }

        String ipHash = hashClientIp(clientIp);

        // Find all linked reports in the unified event cluster (AFAD + Kandilli)
        Set<UUID> clusterReportIds = getClusterReportIds(report.getId());

        // Check if client has already submitted for any report in this cluster
        if (feltReportRepository.existsBySourceReportIdInAndIpHash(clusterReportIds, ipHash)) {
            throw new IllegalStateException("Bu deprem için zaten bildirimde bulundunuz.");
        }

        int intensity = calculateEmsIntensity(request);

        FeltReport entity = new FeltReport();
        entity.setId(UUID.randomUUID());
        entity.setSourceReport(report);
        entity.setReportedAt(Instant.now());
        entity.setCreatedAt(Instant.now());
        entity.setIpHash(ipHash);
        entity.setFeltLevel(request.getFeltLevel() != null ? request.getFeltLevel().toUpperCase(Locale.ROOT).trim() : "MODERATE");
        entity.setMotionType(request.getMotionType() != null ? request.getMotionType().toUpperCase(Locale.ROOT).trim() : null);
        entity.setReaction(request.getReaction() != null ? request.getReaction().toUpperCase(Locale.ROOT).trim() : null);
        entity.setSoundHeard(request.getSoundHeard());
        entity.setDamageObserved(request.getDamageObserved() != null ? request.getDamageObserved().toUpperCase(Locale.ROOT).trim() : "NONE");
        entity.setBuildingFloor(request.getBuildingFloor());

        // KVKK / GDPR compliance: Coarse coordinates rounded to 2 decimal places (~1.1 km)
        if (request.getLatitude() != null && request.getLongitude() != null) {
            entity.setLatitude(BigDecimal.valueOf(request.getLatitude()).setScale(2, RoundingMode.HALF_UP).doubleValue());
            entity.setLongitude(BigDecimal.valueOf(request.getLongitude()).setScale(2, RoundingMode.HALF_UP).doubleValue());
        }

        entity.setProvince(request.getProvince() != null ? request.getProvince().trim() : null);
        entity.setDistrict(request.getDistrict() != null ? request.getDistrict().trim() : null);
        entity.setCalculatedIntensity(intensity);

        feltReportRepository.saveAndFlush(entity);
        log.info("Saved felt report for event {} (intensity={}, province={})", report.getSourceEventId(), intensity, entity.getProvince());

        String clusterKey = buildClusterCacheKey(clusterReportIds);
        evictFeltSummaryAfterCommit(clusterKey);

        // Compute fresh summary directly inside this write transaction without polluting shared cache before commit
        CachedFeltAggregate freshAggregate = computeAggregate(clusterReportIds);
        return toSummaryDto(freshAggregate, true);
    }

    @Transactional(readOnly = true)
    public FeltReportSummaryDto getSummary(String eventIdStr, String clientIp) {
        SourceReport report = reportRepository.findReportByIdString(eventIdStr)
                .orElseThrow(() -> new NoSuchElementException("Deprem bulunamadı: " + eventIdStr));

        Set<UUID> clusterReportIds = getClusterReportIds(report.getId());
        String clusterKey = buildClusterCacheKey(clusterReportIds);
        CachedFeltAggregate aggregate = getOrComputeAggregate(clusterKey, clusterReportIds);

        boolean alreadyReported = false;
        if (aggregate.totalReports() > 0 && clientIp != null && !clientIp.isBlank()) {
            String ipHash = hashClientIp(clientIp);
            alreadyReported = feltReportRepository.existsBySourceReportIdInAndIpHash(clusterReportIds, ipHash);
        }

        return toSummaryDto(aggregate, alreadyReported);
    }

    private CachedFeltAggregate getOrComputeAggregate(String clusterKey, Set<UUID> clusterReportIds) {
        Cache cache = cacheManager != null ? cacheManager.getCache(CacheConfig.CACHE_FELT_SUMMARY) : null;
        if (cache == null) {
            return computeAggregate(clusterReportIds);
        }
        CachedFeltAggregate cached = cache.get(clusterKey, () -> computeAggregate(clusterReportIds));
        return cached != null ? cached : computeAggregate(clusterReportIds);
    }

    private CachedFeltAggregate computeAggregate(Set<UUID> clusterReportIds) {
        List<Object[]> intensityRows = feltReportRepository.getIntensitySummary(clusterReportIds);

        long totalReports = 0L;
        double avgIntensity = 0.0;
        if (!intensityRows.isEmpty()) {
            Object[] row = intensityRows.get(0);
            totalReports = row[0] instanceof Number n ? n.longValue() : 0L;
            avgIntensity = row[1] instanceof Number n ? n.doubleValue() : 0.0;
        }

        if (totalReports == 0L) {
            return new CachedFeltAggregate(
                    0,
                    0.0,
                    "Bildirim Yok",
                    "Henüz bildirim yapılmadı",
                    List.of()
            );
        }

        double roundedAvg = BigDecimal.valueOf(avgIntensity).setScale(1, RoundingMode.HALF_UP).doubleValue();
        String category = getIntensityCategory(avgIntensity);

        // Dominant reaction via SQL aggregation
        List<Object[]> reactionRows = feltReportRepository.findDominantReaction(clusterReportIds, PageRequest.of(0, 1));
        String topReaction = !reactionRows.isEmpty() && reactionRows.get(0)[0] != null
                ? reactionRows.get(0)[0].toString()
                : "SURPRISED";
        String dominantReaction = formatReactionText(topReaction);

        // Group by province via SQL aggregation (Top 10)
        List<Object[]> provRows = feltReportRepository.findProvinceStats(clusterReportIds, PageRequest.of(0, 10));
        List<ProvinceFeltStatDto> provStats = provRows.stream().map(row -> {
            String prov = row[0] != null ? row[0].toString() : "";
            long cnt = row[1] instanceof Number n ? n.longValue() : 0L;
            double pAvg = row[2] instanceof Number n ? n.doubleValue() : 0.0;
            return new ProvinceFeltStatDto(
                    prov,
                    (int) cnt,
                    BigDecimal.valueOf(pAvg).setScale(1, RoundingMode.HALF_UP).doubleValue()
            );
        }).toList();

        return new CachedFeltAggregate((int) totalReports, roundedAvg, category, dominantReaction, provStats);
    }

    private FeltReportSummaryDto toSummaryDto(CachedFeltAggregate aggregate, boolean alreadyReportedByClient) {
        FeltReportSummaryDto summary = new FeltReportSummaryDto();
        summary.setTotalReports(aggregate.totalReports());
        summary.setAverageIntensity(aggregate.averageIntensity());
        summary.setIntensityCategory(aggregate.intensityCategory());
        summary.setDominantReaction(aggregate.dominantReaction());
        summary.setReportsByProvince(List.copyOf(aggregate.reportsByProvince()));
        summary.setAlreadyReportedByClient(alreadyReportedByClient);
        return summary;
    }

    private String buildClusterCacheKey(Set<UUID> clusterReportIds) {
        return clusterReportIds.stream()
                .map(UUID::toString)
                .sorted()
                .collect(Collectors.joining(","));
    }

    private void evictFeltSummaryAfterCommit(String clusterKey) {
        if (cacheManager == null) {
            return;
        }
        Runnable evict = () -> {
            Cache cache = cacheManager.getCache(CacheConfig.CACHE_FELT_SUMMARY);
            if (cache != null) {
                cache.evict(clusterKey);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evict.run();
                }
            });
        } else {
            evict.run();
        }
    }

    /**
     * EMS-98 / European Macroseismic Scale Intensity Estimator (1 to 10)
     */
    public int calculateEmsIntensity(FeltReportRequestDto req) {
        double score = 3.0; // default baseline

        String level = req.getFeltLevel() != null ? req.getFeltLevel().toUpperCase(Locale.ROOT) : "MODERATE";
        switch (level) {
            case "NOT_FELT" -> score = 1.0;
            case "WEAK" -> score = 2.5;
            case "MODERATE" -> score = 4.0;
            case "STRONG" -> score = 6.0;
            case "VIOLENT" -> score = 8.0;
            default -> score = 3.5;
        }

        if (req.getMotionType() != null) {
            switch (req.getMotionType().toUpperCase(Locale.ROOT)) {
                case "SLOW_SWAYING" -> score += 0.2;
                case "RAPID_SHAKING" -> score += 0.5;
                case "JOLTING" -> score += 0.7;
                case "VIBRATION" -> score += 0.1;
            }
        }

        if (req.getReaction() != null) {
            switch (req.getReaction().toUpperCase(Locale.ROOT)) {
                case "SURPRISED" -> score += 0.3;
                case "FRIGHTENED" -> score += 0.8;
                case "RAN_OUTSIDE" -> score += 1.2;
            }
        }

        if (Boolean.TRUE.equals(req.getSoundHeard())) {
            score += 0.3;
        }

        if (req.getDamageObserved() != null) {
            switch (req.getDamageObserved().toUpperCase(Locale.ROOT)) {
                case "HAIRLINE_CRACKS" -> score += 1.5;
                case "OBJECTS_TOPPLED" -> score += 1.0;
                case "STRUCTURAL" -> score += 2.5;
            }
        }

        // Higher floors experience amplified lateral motion; normalize to ground observation
        if (req.getBuildingFloor() != null && req.getBuildingFloor() > 1) {
            double floorDamp = Math.min(0.2 * (req.getBuildingFloor() - 1), 1.5);
            score -= floorDamp;
        }

        int finalScore = (int) Math.round(score);
        return Math.max(1, Math.min(10, finalScore));
    }

    public String getIntensityCategory(double intensity) {
        if (intensity < 2.5) return "EMS-I / II (Fark Edilmedi veya Çok Hafif)";
        if (intensity < 4.5) return "EMS-III / IV (Hafif / Belirgin Sarsıntı)";
        if (intensity < 6.0) return "EMS-V (Güçlü Sarsıntı)";
        if (intensity < 7.5) return "EMS-VI (Hafif Hasar / Şiddetli Sarsıntı)";
        return "EMS-VII+ (Ağır Sarsıntı ve Hasar)";
    }

    private String formatReactionText(String reaction) {
        return switch (reaction.toUpperCase(Locale.ROOT)) {
            case "RAN_OUTSIDE" -> "Pek çok kişi dışarı çıktı";
            case "FRIGHTENED" -> "Korku ve panik hissedildi";
            case "SURPRISED" -> "Şaşkınlık ve hafif tedirginlik";
            case "NO_REACTION" -> "Sakin karşılandı / hissedilmedi";
            default -> "Hissedildi";
        };
    }

    private Set<UUID> getClusterReportIds(UUID rootReportId) {
        Set<UUID> ids = new HashSet<>();
        ids.add(rootReportId);

        List<EventMatch> matches = matchRepository.findAllByReportId(rootReportId);
        for (EventMatch m : matches) {
            if ("AUTO_MATCHED".equals(m.getStatus()) || "MANUAL_MATCHED".equals(m.getStatus())) {
                ids.add(m.getLeftReport().getId());
                ids.add(m.getRightReport().getId());
            }
        }
        return ids;
    }

    private String hashClientIp(String ip) {
        String normalizedIp = (ip != null && !ip.isBlank()) ? ip.trim() : "unknown";
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            javax.crypto.spec.SecretKeySpec keySpec = new javax.crypto.spec.SecretKeySpec(
                    ipSalt.getBytes(StandardCharsets.UTF_8), "HmacSHA256"
            );
            mac.init(keySpec);
            byte[] hash = mac.doFinal(normalizedIp.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 algorithm not available", e);
        }
    }

    private SourceReportRevision resolveCurrentRevision(SourceReport report) {
        if (report.getCurrentRevisionId() != null) {
            return revisionRepository.findById(report.getCurrentRevisionId()).orElse(null);
        }
        return revisionRepository.findFirstBySourceReportIdOrderByRevisionNumberDesc(report.getId()).orElse(null);
    }
}
