package com.ag.deprem.service;

import com.ag.deprem.config.CacheConfig;
import com.ag.deprem.model.dto.EarthquakeDetailDto;
import com.ag.deprem.model.dto.EarthquakeItemDto;
import com.ag.deprem.model.dto.EarthquakesListResponseDto;
import com.ag.deprem.model.dto.FreshnessDto;
import com.ag.deprem.model.dto.LocationInfoDto;
import com.ag.deprem.model.dto.MagnitudeDto;
import com.ag.deprem.model.dto.PageInfoDto;
import com.ag.deprem.model.dto.StatusResponseDto;
import com.ag.deprem.model.entity.EventMatch;
import com.ag.deprem.model.entity.SourceReport;
import com.ag.deprem.model.entity.SourceReportRevision;
import com.ag.deprem.repository.EventMatchRepository;
import com.ag.deprem.repository.SourceReportRepository;
import com.ag.deprem.repository.SourceReportRevisionRepository;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class EarthquakeQueryService {

    static final Duration MAX_QUERY_WINDOW = Duration.ofDays(90);
    static final int MAX_PAGE_INDEX = 1000;

    private final SourceReportRevisionRepository revisionRepository;
    private final SourceReportRepository reportRepository;
    private final EventMatchRepository matchRepository;
    private final SourceStatusTracker statusTracker;
    private final LocationParser locationParser;

    public EarthquakeQueryService(SourceReportRevisionRepository revisionRepository,
                                  SourceReportRepository reportRepository,
                                  EventMatchRepository matchRepository,
                                  SourceStatusTracker statusTracker,
                                  LocationParser locationParser) {
        this.revisionRepository = revisionRepository;
        this.reportRepository = reportRepository;
        this.matchRepository = matchRepository;
        this.statusTracker = statusTracker;
        this.locationParser = locationParser;
    }

    @Cacheable(cacheNames = CacheConfig.CACHE_EARTHQUAKES_LIST, sync = true)
    public EarthquakesListResponseDto queryEarthquakes(Instant start,
                                                       Instant end,
                                                       String window,
                                                       Double minMagnitude,
                                                       Double maxMagnitude,
                                                       String magnitudeType,
                                                       Double minDepthKm,
                                                       Double maxDepthKm,
                                                       String bbox,
                                                       String place,
                                                       String source,
                                                       int page,
                                                       int pageSize,
                                                       String sortParam) {
        String normalizedSource = normalizeAndValidateSource(source);
        String normalizedWindow = normalizeAndValidateWindow(window);
        requireFiniteIfPresent("minMagnitude", minMagnitude);
        requireFiniteIfPresent("maxMagnitude", maxMagnitude);
        requireFiniteIfPresent("minDepthKm", minDepthKm);
        requireFiniteIfPresent("maxDepthKm", maxDepthKm);

        Instant now = Instant.now();
        Instant effectiveEnd = (end != null) ? end : now;
        Instant effectiveStart;
        if (start != null) {
            effectiveStart = start;
        } else if (normalizedWindow != null) {
            effectiveStart = effectiveEnd.minus(windowDuration(normalizedWindow));
        } else {
            effectiveStart = effectiveEnd.minus(24, ChronoUnit.HOURS);
        }

        if (effectiveStart.isAfter(effectiveEnd)) {
            throw new IllegalArgumentException("Parameter 'start' must be before 'end'");
        }
        if (Duration.between(effectiveStart, effectiveEnd).compareTo(MAX_QUERY_WINDOW) > 0) {
            throw new IllegalArgumentException("Sorgu zaman aralığı en fazla 90 gün olabilir");
        }
        if (page > MAX_PAGE_INDEX) {
            throw new IllegalArgumentException("Sayfa numarası en fazla 1000 olabilir");
        }

        int effectivePageSize = Math.clamp(pageSize, 1, 500);
        int effectivePage = Math.max(page, 0);

        SortSpec sortSpec = parseSortSpec(sortParam);
        Pageable pageable = sortSpec.requiresNullsLast()
                ? PageRequest.of(effectivePage, effectivePageSize)
                : PageRequest.of(
                        effectivePage,
                        effectivePageSize,
                        Sort.by(sortSpec.direction(), "occurredAt").and(Sort.by(Sort.Direction.ASC, "id"))
                );

        Double[] bboxCoords = parseBbox(bbox);

        Specification<SourceReportRevision> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            // Match only the active current revision of each source report
            predicates.add(cb.equal(root.get("id"), root.get("sourceReport").get("currentRevisionId")));

            // Time range: occurredAt >= start and occurredAt < end
            predicates.add(cb.greaterThanOrEqualTo(root.get("occurredAt"), effectiveStart));
            predicates.add(cb.lessThan(root.get("occurredAt"), effectiveEnd));

            // Source filter (SARGable equality on normalized uppercase source)
            if (normalizedSource != null) {
                predicates.add(cb.equal(root.get("sourceReport").get("source"), normalizedSource));
            }

            // Magnitude filters
            if (minMagnitude != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("magnitudeValue"), minMagnitude));
            }
            if (maxMagnitude != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("magnitudeValue"), maxMagnitude));
            }
            if (magnitudeType != null && !magnitudeType.isBlank()) {
                String normalizedMagType = magnitudeType.trim().toUpperCase(Locale.ROOT);
                List<String> caseVariants = magnitudeTypeCaseVariants(normalizedMagType);
                if (!caseVariants.isEmpty()) {
                    predicates.add(root.get("magnitudeType").in(caseVariants));
                } else {
                    predicates.add(cb.equal(cb.upper(root.get("magnitudeType")), normalizedMagType));
                }
            }

            // Depth filters
            if (minDepthKm != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("depthKm"), minDepthKm));
            }
            if (maxDepthKm != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("depthKm"), maxDepthKm));
            }

            // Bounding box filter: west, south, east, north
            if (bboxCoords != null) {
                double west = bboxCoords[0];
                double south = bboxCoords[1];
                double east = bboxCoords[2];
                double north = bboxCoords[3];

                predicates.add(cb.greaterThanOrEqualTo(root.get("latitude"), south));
                predicates.add(cb.lessThanOrEqualTo(root.get("latitude"), north));

                if (west <= east) {
                    predicates.add(cb.greaterThanOrEqualTo(root.get("longitude"), west));
                    predicates.add(cb.lessThanOrEqualTo(root.get("longitude"), east));
                } else {
                    // Antimeridian crossing
                    Predicate westPart = cb.greaterThanOrEqualTo(root.get("longitude"), west);
                    Predicate eastPart = cb.lessThanOrEqualTo(root.get("longitude"), east);
                    predicates.add(cb.or(westPart, eastPart));
                }
            }

            // Place search against pre-folded search_text column (avoids nested SQL REPLACE calls)
            if (place != null && !place.isBlank()) {
                String foldedPlace = TurkishTextNormalizer.fold(place.trim());
                if (!foldedPlace.isEmpty()) {
                    String pattern = "%" + escapeLikeWildcards(foldedPlace) + "%";
                    predicates.add(cb.like(root.get("searchText"), pattern, '\\'));
                }
            }

            if (sortSpec.requiresNullsLast()
                    && query != null
                    && !Long.class.equals(query.getResultType())
                    && !long.class.equals(query.getResultType())) {
                Expression<Object> nullRank = cb.selectCase()
                        .when(cb.isNull(root.get(sortSpec.property())), 1)
                        .otherwise(0);
                jakarta.persistence.criteria.Order primaryOrder = sortSpec.direction().isAscending()
                        ? cb.asc(root.get(sortSpec.property()))
                        : cb.desc(root.get(sortSpec.property()));
                query.orderBy(
                        cb.asc(nullRank),
                        primaryOrder,
                        cb.desc(root.get("occurredAt")),
                        cb.asc(root.get("id"))
                );
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<SourceReportRevision> revisionPage = revisionRepository.findAll(spec, pageable);

        List<UUID> reportIds = revisionPage.getContent().stream()
                .map(r -> r.getSourceReport().getId())
                .toList();
        List<EventMatch> matches = reportIds.isEmpty() ? List.of() : matchRepository.findActiveMatchesByReportIds(reportIds);
        Map<UUID, EventMatch> matchByReportId = new HashMap<>();
        for (EventMatch m : matches) {
            if (m.getLeftReport() != null) {
                matchByReportId.putIfAbsent(m.getLeftReport().getId(), m);
            }
            if (m.getRightReport() != null) {
                matchByReportId.putIfAbsent(m.getRightReport().getId(), m);
            }
        }

        List<EarthquakeItemDto> items = revisionPage.getContent().stream()
                .map(rev -> {
                    EarthquakeItemDto dto = mapToItemDto(rev);
                    UUID reportId = rev.getSourceReport().getId();
                    EventMatch match = matchByReportId.get(reportId);
                    if (match != null) {
                        dto.setMatchStatus(match.getStatus());
                        SourceReport partner = match.getLeftReport().getId().equals(reportId)
                                ? match.getRightReport()
                                : match.getLeftReport();
                        if (partner != null) {
                            dto.setMatchedEventId(partner.getSource().toLowerCase(Locale.ROOT) + ":" + partner.getSourceEventId());
                        }
                    }
                    return dto;
                })
                .toList();

        String nextCursor = revisionPage.hasNext() ? String.valueOf(effectivePage + 1) : null;
        PageInfoDto pageInfo = new PageInfoDto(
                revisionPage.getSize(),
                revisionPage.getTotalElements(),
                revisionPage.getTotalPages(),
                revisionPage.getNumber(),
                nextCursor
        );

        FreshnessDto freshness = buildFreshness(normalizedSource, now);

        return new EarthquakesListResponseDto(items, pageInfo, freshness);
    }

    public EarthquakesListResponseDto queryEarthquakes(Instant start,
                                                       Instant end,
                                                       Double minMagnitude,
                                                       Double maxMagnitude,
                                                       String magnitudeType,
                                                       Double minDepthKm,
                                                       Double maxDepthKm,
                                                       String bbox,
                                                       String place,
                                                       String source,
                                                       int page,
                                                       int pageSize,
                                                       String sortParam) {
        return queryEarthquakes(start, end, null, minMagnitude, maxMagnitude, magnitudeType,
                minDepthKm, maxDepthKm, bbox, place, source, page, pageSize, sortParam);
    }

    public EarthquakesListResponseDto queryEarthquakes(Instant start,
                                                       Instant end,
                                                       Double minMagnitude,
                                                       Double maxMagnitude,
                                                       String magnitudeType,
                                                       Double minDepthKm,
                                                       Double maxDepthKm,
                                                       String bbox,
                                                       String place,
                                                       int page,
                                                       int pageSize,
                                                       String sortParam) {
        return queryEarthquakes(start, end, null, minMagnitude, maxMagnitude, magnitudeType,
                minDepthKm, maxDepthKm, bbox, place, null, page, pageSize, sortParam);
    }

    @Cacheable(cacheNames = CacheConfig.CACHE_EARTHQUAKE_DETAIL,
            key = "#idStr != null ? #idStr.trim().toLowerCase(T(java.util.Locale).ROOT) : ''",
            unless = "#result == null")
    public Optional<EarthquakeDetailDto> getEarthquakeDetail(String idStr) {
        Optional<SourceReport> reportOpt = reportRepository.findReportByIdString(idStr);
        if (reportOpt.isEmpty()) {
            return Optional.empty();
        }

        SourceReport report = reportOpt.get();
        List<SourceReportRevision> revisions = revisionRepository
                .findBySourceReportIdOrderByRevisionNumberDesc(report.getId());

        if (revisions.isEmpty()) {
            return Optional.empty();
        }

        SourceReportRevision currentRev = revisions.stream()
                .filter(r -> r.getId().equals(report.getCurrentRevisionId()))
                .findFirst()
                .orElse(revisions.get(0));
        EarthquakeItemDto currentDto = mapToItemDto(currentRev);
        List<EarthquakeItemDto> history = revisions.stream()
                .map(this::mapToItemDto)
                .toList();

        EarthquakeDetailDto detail = new EarthquakeDetailDto(currentDto, history);

        // Find active matches
        List<EventMatch> matches = matchRepository.findAllByReportId(report.getId());
        for (EventMatch m : matches) {
            if ("AUTO_MATCHED".equals(m.getStatus()) || "MANUAL_MATCHED".equals(m.getStatus())) {
                SourceReport partner = m.getLeftReport().getId().equals(report.getId()) ? m.getRightReport() : m.getLeftReport();
                Optional<SourceReportRevision> partnerRevOpt = partner.getCurrentRevisionId() != null
                        ? revisionRepository.findById(partner.getCurrentRevisionId())
                        : revisionRepository.findFirstBySourceReportIdOrderByRevisionNumberDesc(partner.getId());

                if (partnerRevOpt.isPresent()) {
                    detail.setMatchedPartner(mapToItemDto(partnerRevOpt.get()));
                    detail.setMatchStatus(m.getStatus());
                    detail.setMatchReason(m.getDecisionReason());
                    detail.setMatchScore(m.getScore());
                    currentDto.setMatchStatus(m.getStatus());
                    currentDto.setMatchedEventId(partner.getSource().toLowerCase(Locale.ROOT) + ":" + partner.getSourceEventId());
                    break;
                }
            }
        }

        return Optional.of(detail);
    }

    @Cacheable(cacheNames = CacheConfig.CACHE_SYSTEM_STATUS, key = "'status'", sync = true)
    public StatusResponseDto getStatus() {
        Instant now = Instant.now();
        Instant afadFetch = statusTracker.getSourceState("AFAD").getLastSuccessfulFetchAt();
        Instant afadAttempt = statusTracker.getSourceState("AFAD").getLastAttemptAt();
        String afadFreshness = statusTracker.getFreshnessStatus("AFAD", now);

        Instant koeriFetch = statusTracker.getSourceState("KOERI").getLastSuccessfulFetchAt();
        Instant koeriAttempt = statusTracker.getSourceState("KOERI").getLastAttemptAt();
        String koeriFreshness = statusTracker.getFreshnessStatus("KOERI", now);

        Instant afadCoverageFrom = revisionRepository.findEarliestOccurredAtBySource("AFAD").orElse(null);
        Instant koeriCoverageFrom = revisionRepository.findEarliestOccurredAtBySource("KOERI").orElse(null);

        StatusResponseDto.CoverageDto afadCoverage = new StatusResponseDto.CoverageDto(
                afadCoverageFrom,
                afadFetch != null ? afadFetch : now,
                statusTracker.getSourceState("AFAD").isCoverageComplete()
        );

        StatusResponseDto.SourceStatusDto afadStatus = new StatusResponseDto.SourceStatusDto(
                "AFAD",
                afadFreshness,
                afadFetch,
                afadAttempt,
                afadCoverage
        );

        StatusResponseDto.CoverageDto koeriCoverage = new StatusResponseDto.CoverageDto(
                koeriCoverageFrom,
                koeriFetch != null ? koeriFetch : now,
                statusTracker.getSourceState("KOERI").isCoverageComplete()
        );

        StatusResponseDto.SourceStatusDto koeriStatus = new StatusResponseDto.SourceStatusDto(
                "KOERI",
                koeriFreshness,
                koeriFetch,
                koeriAttempt,
                koeriCoverage
        );

        return new StatusResponseDto("available", "live", List.of(afadStatus, koeriStatus));
    }

    private FreshnessDto buildFreshness(String normalizedSource, Instant now) {
        if (normalizedSource != null) {
            return new FreshnessDto(
                    normalizedSource,
                    statusTracker.getLastSuccessfulFetchAt(normalizedSource),
                    statusTracker.getFreshnessStatus(normalizedSource, now)
            );
        }

        Instant afadFetch = statusTracker.getLastSuccessfulFetchAt("AFAD");
        Instant koeriFetch = statusTracker.getLastSuccessfulFetchAt("KOERI");
        String afadStatus = statusTracker.getFreshnessStatus("AFAD", now);
        String koeriStatus = statusTracker.getFreshnessStatus("KOERI", now);

        String worstStatus = freshnessSeverity(koeriStatus) > freshnessSeverity(afadStatus)
                ? koeriStatus
                : afadStatus;

        Instant effectiveFetch;
        if (afadFetch != null && koeriFetch != null) {
            effectiveFetch = afadFetch.isBefore(koeriFetch) ? afadFetch : koeriFetch;
        } else {
            effectiveFetch = afadFetch != null ? afadFetch : koeriFetch;
        }

        return new FreshnessDto("ALL", effectiveFetch, worstStatus);
    }

    private static int freshnessSeverity(String status) {
        if (status == null) {
            return 1;
        }
        return switch (status) {
            case "error" -> 3;
            case "stale" -> 2;
            case "delayed" -> 1;
            default -> 0;
        };
    }

    private EarthquakeItemDto mapToItemDto(SourceReportRevision rev) {
        EarthquakeItemDto dto = new EarthquakeItemDto();
        SourceReport report = rev.getSourceReport();

        dto.setId(report.getSource().toLowerCase(Locale.ROOT) + ":" + report.getSourceEventId());
        dto.setOccurredAt(rev.getOccurredAt());
        dto.setRetrievedAt(rev.getObservedAt());
        dto.setLatitude(rev.getLatitude());
        dto.setLongitude(rev.getLongitude());
        dto.setDepthKm(rev.getDepthKm());

        if (rev.getMagnitudeValue() != null || rev.getMagnitudeType() != null) {
            dto.setMagnitude(new MagnitudeDto(rev.getMagnitudeValue(), rev.getMagnitudeType()));
        }

        dto.setPlace(rev.getLocationText());
        dto.setCountry(rev.getCountry());
        dto.setProvince(rev.getProvince());
        dto.setDistrict(rev.getDistrict());
        dto.setNeighborhood(rev.getNeighborhood());

        LocationInfoDto locInfo = locationParser.parse(
                rev.getLocationText(),
                rev.getProvince(),
                rev.getDistrict(),
                rev.getCountry()
        );
        dto.setIsOffshore(locInfo.getIsOffshore());
        dto.setDistanceToCoastKm(locInfo.getDistanceToCoastKm());
        dto.setNearestSettlement(locInfo.getNearestSettlement());
        dto.setEnvironment(locInfo.getEnvironment());
        dto.setDisplayLocation(locInfo.getDisplayLocation());

        dto.setSource(report.getSource());
        dto.setRevisionNumber(rev.getRevisionNumber());
        dto.setRevisionStatus(rev.getId().equals(report.getCurrentRevisionId()) ? "current" : "superseded");

        dto.setSolutionQuality(rev.getSolutionQuality());
        dto.setMagMd(rev.getMagMd());
        dto.setMagMl(rev.getMagMl());
        dto.setMagMw(rev.getMagMw());

        if (rev.getMagnitudeValue() == null) {
            dto.getDataQuality().add("Büyüklük raporlanmadı");
        }
        if (rev.getDepthKm() == null) {
            dto.getDataQuality().add("Derinlik raporlanmadı");
        }

        return dto;
    }

    private record SortSpec(String property, Sort.Direction direction, boolean requiresNullsLast) {}

    private SortSpec parseSortSpec(String sortParam) {
        if (sortParam == null || sortParam.isBlank()) {
            return new SortSpec("occurredAt", Sort.Direction.DESC, false);
        }
        String[] parts = sortParam.split(":");
        String field = parts[0].trim();
        Sort.Direction direction = (parts.length > 1 && parts[1].trim().equalsIgnoreCase("asc"))
                ? Sort.Direction.ASC
                : Sort.Direction.DESC;

        if ("magnitude".equalsIgnoreCase(field)) {
            return new SortSpec("magnitudeValue", direction, true);
        } else if ("depth".equalsIgnoreCase(field)) {
            return new SortSpec("depthKm", direction, true);
        } else {
            return new SortSpec("occurredAt", direction, false);
        }
    }

    public static String normalizeAndValidateSource(String source) {
        if (source == null || source.isBlank()) {
            return null;
        }
        String normalized = source.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "ALL" -> null;
            case "AFAD", "KOERI" -> normalized;
            default -> throw new IllegalArgumentException("Geçersiz veri kaynağı: " + source.trim());
        };
    }

    public static String normalizeAndValidateWindow(String window) {
        if (window == null || window.isBlank()) {
            return null;
        }
        String normalized = window.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "24h", "3d", "7d", "30d" -> normalized;
            default -> throw new IllegalArgumentException("Geçersiz zaman aralığı: " + window.trim());
        };
    }

    private static Duration windowDuration(String normalizedWindow) {
        return switch (normalizedWindow) {
            case "24h" -> Duration.ofHours(24);
            case "3d" -> Duration.ofDays(3);
            case "7d" -> Duration.ofDays(7);
            case "30d" -> Duration.ofDays(30);
            default -> throw new IllegalArgumentException("Geçersiz zaman aralığı: " + normalizedWindow);
        };
    }

    private static List<String> magnitudeTypeCaseVariants(String normalizedUpper) {
        return switch (normalizedUpper) {
            case "ML" -> List.of("ML", "Ml", "ml");
            case "MW" -> List.of("MW", "Mw", "mw");
            case "MD" -> List.of("MD", "Md", "md");
            case "MB" -> List.of("MB", "Mb", "mb");
            case "MS" -> List.of("MS", "Ms", "ms");
            default -> List.of();
        };
    }

    private static void requireFiniteIfPresent(String paramName, Double value) {
        if (value != null && !Double.isFinite(value)) {
            throw new IllegalArgumentException("Geçersiz sayısal parametre '" + paramName + "': sonlu bir sayı olmalıdır");
        }
    }

    private Double[] parseBbox(String bbox) {
        if (bbox == null || bbox.isBlank()) {
            return null;
        }
        String[] parts = bbox.split(",");
        if (parts.length != 4) {
            throw new IllegalArgumentException("bbox must contain 4 comma-separated values: west,south,east,north");
        }
        try {
            double west = Double.parseDouble(parts[0].trim());
            double south = Double.parseDouble(parts[1].trim());
            double east = Double.parseDouble(parts[2].trim());
            double north = Double.parseDouble(parts[3].trim());

            if (!Double.isFinite(west) || !Double.isFinite(south)
                    || !Double.isFinite(east) || !Double.isFinite(north)) {
                throw new IllegalArgumentException("Malformed numeric value in bbox: " + bbox);
            }
            if (south < -90 || south > 90 || north < -90 || north > 90 || south > north) {
                throw new IllegalArgumentException("Invalid latitude bounds in bbox: south=" + south + ", north=" + north);
            }
            if (west < -180 || west > 180 || east < -180 || east > 180) {
                throw new IllegalArgumentException("Invalid longitude bounds in bbox: west=" + west + ", east=" + east);
            }
            return new Double[]{west, south, east, north};
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Malformed numeric value in bbox: " + bbox);
        }
    }

    private static String escapeLikeWildcards(String input) {
        return input
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
