-- Migration V5: Performance indexes, archive_manifest uniqueness, and redundant index cleanup
-- Compatible with PostgreSQL 16 and H2 (MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE)

-- 1. Speed up active-revision joins (source_report_revision.id = source_report.current_revision_id)
CREATE INDEX IF NOT EXISTS idx_source_report_current_revision ON source_report(current_revision_id);

-- 2. Speed up reverse-side active match lookups on event_match.right_report_id
CREATE INDEX IF NOT EXISTS idx_event_match_right_report ON event_match(right_report_id);

-- 3. Remove any duplicate archive_version rows (keeping newest generated_at) before enforcing uniqueness
DELETE FROM archive_manifest
WHERE id IN (
    SELECT a.id
    FROM archive_manifest a
    JOIN archive_manifest b
      ON a.archive_version = b.archive_version
     AND (
         a.generated_at < b.generated_at
         OR (a.generated_at = b.generated_at AND CAST(a.id AS VARCHAR(64)) < CAST(b.id AS VARCHAR(64)))
     )
);

ALTER TABLE archive_manifest ADD CONSTRAINT uq_archive_manifest_version UNIQUE (archive_version);

-- 4. Drop redundant non-unique indexes already backed by unique constraints (uq_source_event, uq_event_match_reports)
DROP INDEX IF EXISTS idx_report_source_event;
DROP INDEX IF EXISTS idx_match_reports;
