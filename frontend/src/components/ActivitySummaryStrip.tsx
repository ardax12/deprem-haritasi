import React, { useMemo } from 'react';
import type { EarthquakeItem, FilterParams } from '../types/earthquake';
import { getMagnitudeTier } from '../utils/formatters';

interface ActivitySummaryStripProps {
  items: EarthquakeItem[];
  timeRange: FilterParams['timeRange'];
  nowMs?: number;
}

const BUCKET_COUNT = 12;

const RANGE_MS: Record<FilterParams['timeRange'], number> = {
  '24h': 24 * 60 * 60 * 1000,
  '3d': 3 * 24 * 60 * 60 * 1000,
  '7d': 7 * 24 * 60 * 60 * 1000,
  '30d': 30 * 24 * 60 * 60 * 1000
};

const RANGE_LABELS: Record<FilterParams['timeRange'], string> = {
  '24h': 'Son 24s',
  '3d': 'Son 3g',
  '7d': 'Son 7g',
  '30d': 'Son 30g'
};

export const ActivitySummaryStrip: React.FC<ActivitySummaryStripProps> = ({
  items,
  timeRange,
  nowMs
}) => {
  const stats = useMemo(() => {
    const tiers = { green: 0, yellow: 0, orange: 0, red: 0, gray: 0 };
    const buckets = Array.from({ length: BUCKET_COUNT }, () => 0);

    let maxTs = nowMs ?? 0;
    if (nowMs === undefined) {
      for (const it of items) {
        const ts = Date.parse(it.occurredAt);
        if (!Number.isNaN(ts) && ts > maxTs) {
          maxTs = ts;
        }
      }
    }

    const windowMs = RANGE_MS[timeRange];
    const startMs = maxTs - windowMs;
    const bucketWidthMs = windowMs / BUCKET_COUNT;

    for (const item of items) {
      const tier = getMagnitudeTier(item.magnitude?.value);
      tiers[tier] += 1;

      if (maxTs > 0) {
        const ts = Date.parse(item.occurredAt);
        if (!Number.isNaN(ts) && ts >= startMs && ts <= maxTs) {
          const idx = Math.min(BUCKET_COUNT - 1, Math.max(0, Math.floor((ts - startMs) / bucketWidthMs)));
          buckets[idx] += 1;
        }
      }
    }

    const maxBucket = Math.max(1, ...buckets);
    return { tiers, buckets, maxBucket };
  }, [items, timeRange, nowMs]);

  if (items.length === 0) {
    return null;
  }

  const peakCount = Math.max(...stats.buckets);

  return (
    <section className="activity-summary-strip" aria-label="Sismik Dağılım Özeti">
      <div className="activity-tier-row" role="group" aria-label="Büyüklük Dağılımı">
        <span className="activity-tier-pill tier-green">
          <span className="tier-dot" aria-hidden="true" />
          <span className="tier-label">&lt;3.0</span>
          <strong className="tabular-nums">{stats.tiers.green}</strong>
        </span>
        <span className="activity-tier-pill tier-yellow">
          <span className="tier-dot" aria-hidden="true" />
          <span className="tier-label">3.0–4.4</span>
          <strong className="tabular-nums">{stats.tiers.yellow}</strong>
        </span>
        <span className="activity-tier-pill tier-orange">
          <span className="tier-dot" aria-hidden="true" />
          <span className="tier-label">4.5–5.9</span>
          <strong className="tabular-nums">{stats.tiers.orange}</strong>
        </span>
        <span className="activity-tier-pill tier-red">
          <span className="tier-dot" aria-hidden="true" />
          <span className="tier-label">≥6.0</span>
          <strong className="tabular-nums">{stats.tiers.red}</strong>
        </span>
        {stats.tiers.gray > 0 && (
          <span className="activity-tier-pill tier-gray">
            <span className="tier-dot" aria-hidden="true" />
            <span className="tier-label">Belirsiz</span>
            <strong className="tabular-nums">{stats.tiers.gray}</strong>
          </span>
        )}
      </div>

      <div className="activity-spark-row">
        <span className="activity-spark-caption">{RANGE_LABELS[timeRange]} yoğunluk</span>
        <div
          className="activity-sparkbars"
          role="img"
          aria-label={`${RANGE_LABELS[timeRange]} zaman içi sismik yoğunluk grafiği, en yoğun dilimde ${peakCount} olay`}
        >
          {stats.buckets.map((count, idx) => {
            const pct = count === 0 ? 8 : Math.max(18, Math.round((count / stats.maxBucket) * 100));
            return (
              <span
                key={idx}
                className={`sparkbar-col ${count === 0 ? 'empty' : ''}`}
                style={{ height: `${pct}%` }}
                title={`${count} olay`}
              />
            );
          })}
        </div>
      </div>
    </section>
  );
};
