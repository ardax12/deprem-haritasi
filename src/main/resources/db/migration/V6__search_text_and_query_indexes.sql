-- Migration V6: Pre-folded search_text column and composite query indexes
-- Compatible with PostgreSQL 16 and H2 (MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE)

-- 1. Add pre-folded search_text column on source_report_revision for diacritic-insensitive place search
ALTER TABLE source_report_revision ADD COLUMN IF NOT EXISTS search_text VARCHAR(800);

UPDATE source_report_revision
SET search_text = SUBSTRING(
    LOWER(
        REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(
        REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(
        REPLACE(
            COALESCE(location_text, '') || ' ' || COALESCE(province, '') || ' ' || COALESCE(district, ''),
            'İ', 'i'), 'I', 'i'), 'ı', 'i'),
            'Ş', 's'), 'ş', 's'),
            'Ğ', 'g'), 'ğ', 'g'),
            'Ü', 'u'), 'ü', 'u'),
            'Ö', 'o'), 'ö', 'o'),
            'Ç', 'c'), 'ç', 'c')
    ),
    1,
    800
)
WHERE search_text IS NULL;

-- 2. Drop redundant single-column index already covered by V3's leading column idx_revision_report_occurred(occurred_at, latitude, longitude)
DROP INDEX IF EXISTS idx_revision_occurred_at;

-- 3. Composite index for felt_report dominant reaction aggregation
CREATE INDEX IF NOT EXISTS idx_felt_report_reaction ON felt_report(source_report_id, reaction);

-- 4. Composite index for per-source status min/max occurred_at queries and report revision lookups
CREATE INDEX IF NOT EXISTS idx_revision_source_report_occurred ON source_report_revision(source_report_id, occurred_at);

-- 5. Composite index for SARGable source + current_revision_id joins
CREATE INDEX IF NOT EXISTS idx_source_report_source_current_rev ON source_report(source, current_revision_id);
