package com.ag.deprem.service;

import com.ag.deprem.model.entity.EventGroup;
import com.ag.deprem.model.entity.EventGroupMember;
import com.ag.deprem.model.entity.EventMatch;
import com.ag.deprem.model.entity.SourceReport;
import com.ag.deprem.model.entity.SourceReportRevision;
import com.ag.deprem.repository.EventGroupMemberRepository;
import com.ag.deprem.repository.EventGroupRepository;
import com.ag.deprem.repository.EventMatchRepository;
import com.ag.deprem.repository.SourceReportRevisionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class EventMatchingService {

    private static final Logger log = LoggerFactory.getLogger(EventMatchingService.class);
    private static final String ALGORITHM_VERSION = "2.0-composite";

    private final EventMatchRepository matchRepository;
    private final EventGroupRepository groupRepository;
    private final EventGroupMemberRepository memberRepository;
    private final SourceReportRevisionRepository revisionRepository;
    private final TransactionTemplate requiresNewTxTemplate;
    private final ReentrantLock matchingLock = new ReentrantLock();

    private final long maxTimeDeltaSeconds;
    private final double maxDistanceKm;
    private final double autoMatchThreshold;
    private final double scoreMargin;

    public EventMatchingService(EventMatchRepository matchRepository,
                                EventGroupRepository groupRepository,
                                EventGroupMemberRepository memberRepository,
                                SourceReportRevisionRepository revisionRepository,
                                PlatformTransactionManager transactionManager,
                                @Value("${app.matching.time-window-seconds:120}") long maxTimeDeltaSeconds,
                                @Value("${app.matching.max-distance-km:50.0}") double maxDistanceKm,
                                @Value("${app.matching.auto-match-threshold:0.70}") double autoMatchThreshold,
                                @Value("${app.matching.score-margin:0.10}") double scoreMargin) {
        this.matchRepository = matchRepository;
        this.groupRepository = groupRepository;
        this.memberRepository = memberRepository;
        this.revisionRepository = revisionRepository;
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTxTemplate = txTemplate;
        this.maxTimeDeltaSeconds = maxTimeDeltaSeconds;
        this.maxDistanceKm = maxDistanceKm;
        this.autoMatchThreshold = autoMatchThreshold;
        this.scoreMargin = scoreMargin;
    }

    public static class CandidateEvaluation {
        private final SourceReportRevision otherRevision;
        private final long timeDeltaSeconds;
        private final double distanceKm;
        private final Double depthDeltaKm;
        private final Double magnitudeDelta;
        private final double score;

        public CandidateEvaluation(SourceReportRevision otherRevision, long timeDeltaSeconds, double distanceKm,
                                   Double depthDeltaKm, Double magnitudeDelta, double score) {
            this.otherRevision = otherRevision;
            this.timeDeltaSeconds = timeDeltaSeconds;
            this.distanceKm = distanceKm;
            this.depthDeltaKm = depthDeltaKm;
            this.magnitudeDelta = magnitudeDelta;
            this.score = score;
        }

        public SourceReportRevision getOtherRevision() { return otherRevision; }
        public long getTimeDeltaSeconds() { return timeDeltaSeconds; }
        public double getDistanceKm() { return distanceKm; }
        public Double getDepthDeltaKm() { return depthDeltaKm; }
        public Double getMagnitudeDelta() { return magnitudeDelta; }
        public double getScore() { return score; }
    }

    /**
     * Evaluates matches for a newly created or updated SourceReportRevision against other sources.
     * Serialized across sources so concurrent AFAD/KOERI ingestion cannot collide on unique constraints.
     */
    public void evaluateMatchesForReport(SourceReport report, SourceReportRevision currentRev) {
        if (report == null || currentRev == null) {
            return;
        }
        matchingLock.lock();
        try {
            requiresNewTxTemplate.executeWithoutResult(status -> evaluateMatchesForReportInTx(report, currentRev));
        } finally {
            matchingLock.unlock();
        }
    }

    private void evaluateMatchesForReportInTx(SourceReport report, SourceReportRevision currentRev) {
        Instant occurredAt = currentRev.getOccurredAt();
        Instant windowStart = occurredAt.minusSeconds(maxTimeDeltaSeconds);
        Instant windowEnd = occurredAt.plusSeconds(maxTimeDeltaSeconds);

        // Fetch current revisions of reports from any source within the inclusive time window
        List<SourceReportRevision> windowRevisions = revisionRepository.findAllCurrentRevisionsInclusiveBetween(windowStart, windowEnd);
        Set<UUID> rejectedPartnerIds = findRejectedPartnerIds(report.getId());

        List<CandidateEvaluation> candidates = new ArrayList<>();

        for (SourceReportRevision otherRev : windowRevisions) {
            SourceReport otherReport = otherRev.getSourceReport();

            // Disallow matching report from the same source, same report ID, or manually REJECTED pairs
            if (otherReport.getId().equals(report.getId()) ||
                otherReport.getSource().equalsIgnoreCase(report.getSource()) ||
                rejectedPartnerIds.contains(otherReport.getId())) {
                continue;
            }

            long timeDelta = Math.abs(Duration.between(occurredAt, otherRev.getOccurredAt()).toSeconds());
            if (timeDelta > maxTimeDeltaSeconds) {
                continue;
            }

            double distance = haversineDistanceKm(
                    currentRev.getLatitude(), currentRev.getLongitude(),
                    otherRev.getLatitude(), otherRev.getLongitude()
            );

            if (distance > maxDistanceKm) {
                continue;
            }

            Double depthDelta = null;
            if (currentRev.getDepthKm() != null && otherRev.getDepthKm() != null) {
                depthDelta = Math.abs(currentRev.getDepthKm() - otherRev.getDepthKm());
            }

            Double magDelta = computeComparableMagnitudeDelta(currentRev, otherRev);

            double score = computeScore(timeDelta, distance, depthDelta, magDelta);
            candidates.add(new CandidateEvaluation(otherRev, timeDelta, distance, depthDelta, magDelta, score));
        }

        if (candidates.isEmpty()) {
            return;
        }

        // Sort candidates descending by score
        candidates.sort(Comparator.comparingDouble(CandidateEvaluation::getScore).reversed());

        CandidateEvaluation bestCandidate = candidates.get(0);
        boolean marginSatisfied = true;
        if (candidates.size() > 1) {
            double secondScore = candidates.get(1).getScore();
            if ((bestCandidate.getScore() - secondScore) < scoreMargin) {
                marginSatisfied = false;
            }
        }

        // Mutual best match check: verify if report is also best candidate for otherReport with symmetric margin
        SourceReportRevision partnerRev = bestCandidate.getOtherRevision();
        SourceReport partnerReport = partnerRev.getSourceReport();

        boolean mutualBest = isMutualBestMatch(partnerReport, partnerRev, report);

        for (CandidateEvaluation candidate : candidates) {
            SourceReport otherRep = candidate.getOtherRevision().getSourceReport();
            boolean isBest = otherRep.getId().equals(partnerReport.getId());

            String status;
            String reason;

            if (isBest && mutualBest && marginSatisfied && candidate.getScore() >= autoMatchThreshold
                    && !hasConflictingManualMatch(report.getId(), otherRep.getId())
                    && !isProtectedManualPair(report.getId(), otherRep.getId())) {
                status = "AUTO_MATCHED";
                reason = String.format(Locale.ROOT, "Otomatik eşleşme (Skor: %.2f, Zaman farkı: %d sn, Mesafe: %.1f km)",
                        candidate.getScore(), candidate.getTimeDeltaSeconds(), candidate.getDistanceKm());
            } else if (candidate.getScore() >= 0.40) {
                status = "REVIEW_REQUIRED";
                reason = isBest
                        ? (mutualBest ? "Skor marjı yetersiz veya eşiğe yakın" : "Karşılıklı en iyi aday eşleşmedi")
                        : "İkincil aday";
            } else {
                status = "CANDIDATE";
                reason = "Aday puanı düşük";
            }

            if ("AUTO_MATCHED".equals(status)) {
                // Enforce strict 1:1 active AUTO_MATCHED invariant before activating this pair
                supersedeConflictingAutoMatches(report.getId(), otherRep.getId());
                supersedeConflictingAutoMatches(otherRep.getId(), report.getId());
            }

            boolean autoMatchedActive = saveOrUpdateMatch(
                    report, currentRev, otherRep, candidate.getOtherRevision(), candidate, status, reason);

            if (autoMatchedActive) {
                linkReportsInEventGroup(report, currentRev, otherRep, candidate.getOtherRevision());
            }
        }
    }

    private Set<UUID> findRejectedPartnerIds(UUID reportId) {
        Set<UUID> rejected = new HashSet<>();
        for (EventMatch m : matchRepository.findAllByReportId(reportId)) {
            if ("REJECTED".equals(m.getStatus())) {
                UUID partnerId = m.getLeftReport().getId().equals(reportId)
                        ? m.getRightReport().getId()
                        : m.getLeftReport().getId();
                rejected.add(partnerId);
            }
        }
        return rejected;
    }

    private boolean isProtectedManualPair(UUID reportIdA, UUID reportIdB) {
        return matchRepository.findMatchBetweenReports(reportIdA, reportIdB)
                .map(existing -> "MANUAL".equalsIgnoreCase(existing.getDecisionType())
                        || "MANUAL_MATCHED".equals(existing.getStatus())
                        || "REJECTED".equals(existing.getStatus()))
                .orElse(false);
    }

    private boolean isMutualBestMatch(SourceReport partnerReport, SourceReportRevision partnerRev,
                                      SourceReport targetReport) {
        Instant partnerTime = partnerRev.getOccurredAt();
        List<SourceReportRevision> candidatesForPartner = revisionRepository.findAllCurrentRevisionsInclusiveBetween(
                partnerTime.minusSeconds(maxTimeDeltaSeconds),
                partnerTime.plusSeconds(maxTimeDeltaSeconds)
        );
        Set<UUID> partnerRejectedIds = findRejectedPartnerIds(partnerReport.getId());

        double highestScore = -1.0;
        double secondHighestScore = -1.0;
        UUID bestReportId = null;

        for (SourceReportRevision rev : candidatesForPartner) {
            SourceReport candidateReport = rev.getSourceReport();
            if (candidateReport.getSource().equalsIgnoreCase(partnerReport.getSource())
                    || partnerRejectedIds.contains(candidateReport.getId())) {
                continue;
            }

            long td = Math.abs(Duration.between(partnerTime, rev.getOccurredAt()).toSeconds());
            if (td > maxTimeDeltaSeconds) continue;

            double dist = haversineDistanceKm(partnerRev.getLatitude(), partnerRev.getLongitude(), rev.getLatitude(), rev.getLongitude());
            if (dist > maxDistanceKm) continue;

            Double depthDelta = (partnerRev.getDepthKm() != null && rev.getDepthKm() != null)
                    ? Math.abs(partnerRev.getDepthKm() - rev.getDepthKm()) : null;
            Double magDelta = computeComparableMagnitudeDelta(partnerRev, rev);

            double s = computeScore(td, dist, depthDelta, magDelta);
            if (s > highestScore) {
                secondHighestScore = highestScore;
                highestScore = s;
                bestReportId = candidateReport.getId();
            } else if (s > secondHighestScore) {
                secondHighestScore = s;
            }
        }

        if (!targetReport.getId().equals(bestReportId)) {
            return false;
        }
        return secondHighestScore < 0.0 || (highestScore - secondHighestScore) >= scoreMargin;
    }

    private boolean hasConflictingManualMatch(UUID reportIdA, UUID reportIdB) {
        return hasManualMatchWithOther(reportIdA, reportIdB) || hasManualMatchWithOther(reportIdB, reportIdA);
    }

    private boolean hasManualMatchWithOther(UUID reportId, UUID allowedPartnerId) {
        for (EventMatch m : matchRepository.findAllByReportId(reportId)) {
            if ("MANUAL_MATCHED".equals(m.getStatus())) {
                UUID partnerId = m.getLeftReport().getId().equals(reportId)
                        ? m.getRightReport().getId()
                        : m.getLeftReport().getId();
                if (!partnerId.equals(allowedPartnerId)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void supersedeConflictingAutoMatches(UUID reportId, UUID newPartnerId) {
        Instant now = Instant.now();
        for (EventMatch m : matchRepository.findAllByReportId(reportId)) {
            if (!"AUTO_MATCHED".equals(m.getStatus())) {
                continue;
            }
            UUID otherId = m.getLeftReport().getId().equals(reportId)
                    ? m.getRightReport().getId()
                    : m.getLeftReport().getId();
            if (!otherId.equals(newPartnerId)) {
                m.setStatus("SUPERSEDED");
                m.setDecisionReason("Daha yüksek skorlu karşılıklı eşleşme nedeniyle geçersiz kılındı");
                m.setUpdatedAt(now);
                matchRepository.save(m);
                detachAutoGroupMembership(reportId);
                detachAutoGroupMembership(otherId);
            }
        }
    }

    private boolean saveOrUpdateMatch(SourceReport reportA, SourceReportRevision revA,
                                      SourceReport reportB, SourceReportRevision revB,
                                      CandidateEvaluation eval, String status, String reason) {
        // Enforce canonical ordering: UUID ordering
        SourceReport leftRep = reportA.getId().compareTo(reportB.getId()) <= 0 ? reportA : reportB;
        SourceReport rightRep = leftRep == reportA ? reportB : reportA;
        UUID leftRevId = leftRep == reportA ? revA.getId() : revB.getId();
        UUID rightRevId = leftRep == reportA ? revB.getId() : revA.getId();

        Instant now = Instant.now();
        Optional<EventMatch> existingOpt = matchRepository.findMatchBetweenReports(leftRep.getId(), rightRep.getId());
        if (existingOpt.isPresent()) {
            EventMatch existing = existingOpt.get();
            if ("MANUAL".equalsIgnoreCase(existing.getDecisionType())
                    || "MANUAL_MATCHED".equals(existing.getStatus())
                    || "REJECTED".equals(existing.getStatus())) {
                log.debug("Preserving manual match decision ({}) between {} and {}",
                        existing.getStatus(), leftRep.getId(), rightRep.getId());
                return false;
            }
        }

        EventMatch match = existingOpt.orElseGet(() -> {
            EventMatch m = new EventMatch();
            m.setId(UUID.randomUUID());
            m.setLeftReport(leftRep);
            m.setRightReport(rightRep);
            m.setCreatedAt(now);
            return m;
        });

        match.setAlgorithmVersion(ALGORITHM_VERSION);
        match.setTimeDeltaSeconds(eval.getTimeDeltaSeconds());
        match.setDistanceKm(eval.getDistanceKm());
        match.setDepthDeltaKm(eval.getDepthDeltaKm());
        match.setMagnitudeDelta(eval.getMagnitudeDelta());
        match.setScore(eval.getScore());
        match.setStatus(status);
        match.setDecisionType("AUTO");
        match.setDecisionReason(reason);
        match.setLeftRevisionId(leftRevId);
        match.setRightRevisionId(rightRevId);
        match.setUpdatedAt(now);

        matchRepository.save(match);
        return "AUTO_MATCHED".equals(status);
    }

    private void linkReportsInEventGroup(SourceReport reportA, SourceReportRevision revA,
                                         SourceReport reportB, SourceReportRevision revB) {
        Optional<EventGroupMember> memberAOpt = memberRepository.findBySourceReportId(reportA.getId());
        Optional<EventGroupMember> memberBOpt = memberRepository.findBySourceReportId(reportB.getId());

        Instant now = Instant.now();
        SourceReportRevision prefRev = reportA.getSource().equalsIgnoreCase("AFAD") ? revA : revB;

        if (memberAOpt.isPresent() && memberBOpt.isPresent()) {
            EventGroupMember memberA = memberAOpt.get();
            EventGroupMember memberB = memberBOpt.get();
            memberA.setSourceRevisionId(revA.getId());
            memberB.setSourceRevisionId(revB.getId());
            EventGroup groupA = memberA.getEventGroup();
            EventGroup groupB = memberB.getEventGroup();
            if (groupA.getId().equals(groupB.getId())) {
                memberRepository.save(memberA);
                memberRepository.save(memberB);
                refreshEventGroupMetadata(groupA, prefRev, now);
                return;
            }

            // Merge distinct groups cleanly when one group can absorb the partner without source collision
            boolean groupAHasBSource = memberRepository.findByEventGroupId(groupA.getId()).stream()
                    .anyMatch(m -> !m.getSourceReport().getId().equals(reportB.getId())
                            && m.getSourceReport().getSource().equalsIgnoreCase(reportB.getSource()));
            if (!groupAHasBSource) {
                memberRepository.save(memberA);
                memberB.setEventGroup(groupA);
                memberRepository.saveAndFlush(memberB);
                cleanupDissolvedGroupIfNeeded(groupB);
                refreshEventGroupMetadata(groupA, prefRev, now);
                return;
            }

            boolean groupBHasASource = memberRepository.findByEventGroupId(groupB.getId()).stream()
                    .anyMatch(m -> !m.getSourceReport().getId().equals(reportA.getId())
                            && m.getSourceReport().getSource().equalsIgnoreCase(reportA.getSource()));
            if (!groupBHasASource) {
                memberRepository.save(memberB);
                memberA.setEventGroup(groupB);
                memberRepository.saveAndFlush(memberA);
                cleanupDissolvedGroupIfNeeded(groupA);
                refreshEventGroupMetadata(groupB, prefRev, now);
                return;
            }

            memberRepository.save(memberA);
            memberRepository.save(memberB);
            return;
        }

        EventGroup targetGroup;
        if (memberAOpt.isPresent()) {
            EventGroupMember memberA = memberAOpt.get();
            memberA.setSourceRevisionId(revA.getId());
            memberRepository.save(memberA);
            targetGroup = memberA.getEventGroup();
            boolean sameSourceExists = memberRepository.findByEventGroupId(targetGroup.getId()).stream()
                    .anyMatch(m -> m.getSourceReport().getSource().equalsIgnoreCase(reportB.getSource()));
            if (!sameSourceExists) {
                createGroupMember(targetGroup, reportB, revB, now);
            }
            refreshEventGroupMetadata(targetGroup, prefRev, now);
        } else if (memberBOpt.isPresent()) {
            EventGroupMember memberB = memberBOpt.get();
            memberB.setSourceRevisionId(revB.getId());
            memberRepository.save(memberB);
            targetGroup = memberB.getEventGroup();
            boolean sameSourceExists = memberRepository.findByEventGroupId(targetGroup.getId()).stream()
                    .anyMatch(m -> m.getSourceReport().getSource().equalsIgnoreCase(reportA.getSource()));
            if (!sameSourceExists) {
                createGroupMember(targetGroup, reportA, revA, now);
            }
            refreshEventGroupMetadata(targetGroup, prefRev, now);
        } else {
            // Create a new unified EventGroup
            targetGroup = new EventGroup();
            targetGroup.setId(UUID.randomUUID());
            targetGroup.setCreatedAt(now);
            targetGroup.setStatus("AUTO_CONFIRMED");
            applyEventGroupMetadata(targetGroup, prefRev, now);

            targetGroup = groupRepository.save(targetGroup);

            createGroupMember(targetGroup, reportA, revA, now);
            createGroupMember(targetGroup, reportB, revB, now);
        }
    }

    private void refreshEventGroupMetadata(EventGroup group, SourceReportRevision prefRev, Instant now) {
        applyEventGroupMetadata(group, prefRev, now);
        groupRepository.save(group);
    }

    private void applyEventGroupMetadata(EventGroup group, SourceReportRevision prefRev, Instant now) {
        group.setTitle(truncateTitle(prefRev.getLocationText()));
        group.setOccurredAt(prefRev.getOccurredAt());
        group.setLatitude(prefRev.getLatitude());
        group.setLongitude(prefRev.getLongitude());
        group.setPreferredMagnitudeValue(prefRev.getMagnitudeValue());
        group.setPreferredMagnitudeType(prefRev.getMagnitudeType());
        group.setUpdatedAt(now);
    }

    private String truncateTitle(String locationText) {
        if (locationText == null || locationText.isBlank()) {
            return "Bilinmeyen Bölge";
        }
        String trimmed = locationText.trim();
        return trimmed.length() <= 256 ? trimmed : trimmed.substring(0, 256);
    }

    private void detachAutoGroupMembership(UUID reportId) {
        Optional<EventGroupMember> memberOpt = memberRepository.findBySourceReportId(reportId);
        if (memberOpt.isEmpty()) {
            return;
        }
        EventGroupMember member = memberOpt.get();
        if (!"AUTO".equalsIgnoreCase(member.getMembershipType())) {
            return;
        }
        EventGroup group = member.getEventGroup();
        memberRepository.delete(member);
        memberRepository.flush();

        cleanupDissolvedGroupIfNeeded(group);
    }

    private void cleanupDissolvedGroupIfNeeded(EventGroup group) {
        List<EventGroupMember> remaining = memberRepository.findByEventGroupId(group.getId());
        if (remaining.isEmpty()) {
            groupRepository.delete(group);
            groupRepository.flush();
        } else if (remaining.size() == 1 && "AUTO".equalsIgnoreCase(remaining.get(0).getMembershipType())) {
            // Dissolve orphaned 1-member automatic event group
            memberRepository.delete(remaining.get(0));
            memberRepository.flush();
            groupRepository.delete(group);
            groupRepository.flush();
        }
    }

    private void createGroupMember(EventGroup group, SourceReport report, SourceReportRevision rev, Instant now) {
        EventGroupMember member = new EventGroupMember();
        member.setId(UUID.randomUUID());
        member.setEventGroup(group);
        member.setSourceReport(report);
        member.setSourceRevisionId(rev.getId());
        member.setMembershipType("AUTO");
        member.setCreatedAt(now);
        memberRepository.save(member);
    }

    /**
     * Re-evaluates matches when a revision changes by marking previous matches as SUPERSEDED.
     */
    public void handleRevisionChange(SourceReport report, SourceReportRevision newRevision) {
        if (report == null || newRevision == null) {
            return;
        }
        matchingLock.lock();
        try {
            requiresNewTxTemplate.executeWithoutResult(status -> {
                List<EventMatch> existingMatches = matchRepository.findAllByReportId(report.getId());
                Instant now = Instant.now();
                for (EventMatch m : existingMatches) {
                    if ("AUTO_MATCHED".equals(m.getStatus()) || "CANDIDATE".equals(m.getStatus()) || "REVIEW_REQUIRED".equals(m.getStatus())) {
                        m.setStatus("SUPERSEDED");
                        m.setDecisionReason("Kaynak raporu güncellendi (Yeni Revizyon #" + newRevision.getRevisionNumber() + ")");
                        m.setUpdatedAt(now);
                        matchRepository.save(m);
                    }
                }

                // Clean up automatic group membership and any orphaned 1-member group
                detachAutoGroupMembership(report.getId());

                evaluateMatchesForReportInTx(report, newRevision);
            });
        } finally {
            matchingLock.unlock();
        }
    }

    private double computeScore(long timeDelta, double distanceKm, Double depthDelta, Double magDelta) {
        double timeScore = Math.max(0.0, 1.0 - ((double) timeDelta / maxTimeDeltaSeconds));
        double distScore = Math.max(0.0, 1.0 - (distanceKm / maxDistanceKm));

        double baseScore = (0.60 * timeScore) + (0.40 * distScore);

        if (magDelta != null) {
            if (magDelta <= 0.5) {
                baseScore += 0.05;
            } else if (magDelta > 1.5) {
                baseScore -= 0.10;
            }
        }

        if (depthDelta != null && depthDelta <= 10.0) {
            baseScore += 0.03;
        }

        return Math.clamp(baseScore, 0.0, 1.0);
    }

    public static double haversineDistanceKm(double lat1, double lon1, double lat2, double lon2) {
        final double R = 6371.0088; // Earth's mean radius in km
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
                Math.sin(dLon / 2) * Math.sin(dLon / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return R * c;
    }

    private Double computeComparableMagnitudeDelta(SourceReportRevision revA, SourceReportRevision revB) {
        if (revA == null || revB == null) {
            return null;
        }
        if (revA.getMagMw() != null && revB.getMagMw() != null) {
            return Math.abs(revA.getMagMw() - revB.getMagMw());
        } else if (revA.getMagMl() != null && revB.getMagMl() != null) {
            return Math.abs(revA.getMagMl() - revB.getMagMl());
        } else if (revA.getMagMd() != null && revB.getMagMd() != null) {
            return Math.abs(revA.getMagMd() - revB.getMagMd());
        } else if (revA.getMagnitudeType() != null && revB.getMagnitudeType() != null
                && revA.getMagnitudeType().equalsIgnoreCase(revB.getMagnitudeType())
                && revA.getMagnitudeValue() != null && revB.getMagnitudeValue() != null) {
            return Math.abs(revA.getMagnitudeValue() - revB.getMagnitudeValue());
        }
        return null;
    }
}
