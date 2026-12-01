package com.ag.deprem.repository;

import com.ag.deprem.model.entity.SourceReportRevision;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SourceReportRevisionRepository extends JpaRepository<SourceReportRevision, UUID>, JpaSpecificationExecutor<SourceReportRevision> {

    @Override
    @EntityGraph(attributePaths = "sourceReport")
    Page<SourceReportRevision> findAll(Specification<SourceReportRevision> spec, Pageable pageable);

    List<SourceReportRevision> findBySourceReportIdOrderByRevisionNumberDesc(UUID sourceReportId);

    Optional<SourceReportRevision> findFirstBySourceReportIdOrderByRevisionNumberDesc(UUID sourceReportId);

    @Query("SELECT r FROM SourceReportRevision r WHERE r.id = r.sourceReport.currentRevisionId AND r.occurredAt >= :start AND r.occurredAt < :end ORDER BY r.occurredAt DESC")
    Page<SourceReportRevision> findCurrentRevisionsBetween(@Param("start") Instant start, @Param("end") Instant end, Pageable pageable);

    @Query("SELECT r FROM SourceReportRevision r JOIN FETCH r.sourceReport WHERE r.id = r.sourceReport.currentRevisionId AND r.occurredAt >= :start AND r.occurredAt < :end ORDER BY r.occurredAt ASC")
    List<SourceReportRevision> findAllCurrentRevisionsBetween(@Param("start") Instant start, @Param("end") Instant end);

    @EntityGraph(attributePaths = "sourceReport")
    @Query("SELECT r FROM SourceReportRevision r WHERE r.id = r.sourceReport.currentRevisionId AND r.occurredAt >= :start AND r.occurredAt < :end ORDER BY r.occurredAt ASC, r.id ASC")
    Slice<SourceReportRevision> findCurrentRevisionsSliceBetween(@Param("start") Instant start, @Param("end") Instant end, Pageable pageable);

    @Query("SELECT r FROM SourceReportRevision r JOIN FETCH r.sourceReport WHERE r.id = r.sourceReport.currentRevisionId AND r.occurredAt >= :start AND r.occurredAt <= :end ORDER BY r.occurredAt ASC")
    List<SourceReportRevision> findAllCurrentRevisionsInclusiveBetween(@Param("start") Instant start, @Param("end") Instant end);

    @Query("SELECT r FROM SourceReportRevision r JOIN FETCH r.sourceReport sr WHERE r.id = sr.currentRevisionId AND sr.source = :source AND r.occurredAt >= :start AND r.occurredAt <= :end")
    List<SourceReportRevision> findCurrentRevisionsBySourceBetween(@Param("source") String source, @Param("start") Instant start, @Param("end") Instant end);

    // Keep JPQL aggregate function names lowercase: under -Duser.language=tr -Duser.country=TR,
    // Hibernate lowercases uppercase "MIN" with the default locale into Turkish dotless "mın",
    // which PostgreSQL rejects with "function mın(timestamp with time zone) does not exist".
    @Query("SELECT max(r.occurredAt) FROM SourceReportRevision r")
    Optional<Instant> findLatestOccurredAt();

    @Query("SELECT min(r.occurredAt) FROM SourceReportRevision r")
    Optional<Instant> findEarliestOccurredAt();

    @Query("SELECT max(r.occurredAt) FROM SourceReportRevision r WHERE r.sourceReport.source = :source")
    Optional<Instant> findLatestOccurredAtBySource(@Param("source") String source);

    @Query("SELECT min(r.occurredAt) FROM SourceReportRevision r WHERE r.sourceReport.source = :source")
    Optional<Instant> findEarliestOccurredAtBySource(@Param("source") String source);

    @Query("SELECT r FROM SourceReportRevision r JOIN FETCH r.sourceReport WHERE r.id = r.sourceReport.currentRevisionId AND r.occurredAt < :cutoff ORDER BY r.occurredAt ASC")
    List<SourceReportRevision> findCurrentRevisionsOccurredBefore(@Param("cutoff") Instant cutoff);

    @EntityGraph(attributePaths = "sourceReport")
    @Query("SELECT r FROM SourceReportRevision r WHERE r.id = r.sourceReport.currentRevisionId AND r.occurredAt >= :since AND r.magnitudeValue >= :minMagnitude ORDER BY r.occurredAt DESC, r.id ASC")
    List<SourceReportRevision> findRecentSignificantForSitemap(@Param("since") Instant since,
                                                               @Param("minMagnitude") double minMagnitude,
                                                               Pageable pageable);

    @Query("SELECT r.occurredAt, r.province, r.locationText FROM SourceReportRevision r WHERE r.id = r.sourceReport.currentRevisionId AND r.occurredAt >= :since ORDER BY r.occurredAt DESC")
    List<Object[]> findRecentCurrentOccurredAtAndLocation(@Param("since") Instant since, Pageable pageable);
}
