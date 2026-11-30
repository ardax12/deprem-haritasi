import React, { useMemo } from 'react';
import type { EarthquakeItem, FilterParams } from '../types/earthquake';
import type { MagnitudeTierFilter } from '../utils/eventGrouping';
import { getMagnitudeTier } from '../utils/formatters';

interface ActivitySummaryStripProps {
  items: EarthquakeItem[];
  timeRange: FilterParams['timeRange'];
  nowMs?: number;
  activeTier?: MagnitudeTierFilter;
  onSelectTier?: (tier: MagnitudeTierFilter) => void;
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

interface TierDef {
  id: Exclude<MagnitudeTierFilter, null>;
  className: string;
  label: string;
  ariaLabel: string;
}

const TIER_DEFS: readonly TierDef[] = [
  { id: 'green', className: 'tier-green', label: '<3.0', ariaLabel: 'Büyüklük 3.0 altı' },
  { id: 'yellow', className: 'tier-yellow', label: '3.0–4.4', ariaLabel: 'Büyüklük 3.0 ile 4.4 arası' },
  { id: 'orange', className: 'tier-orange', label: '4.5–5.9', ariaLabel: 'Büyüklük 4.5 ile 5.9 arası' },
  { id: 'red', className: 'tier-red', label: '≥6.0', ariaLabel: 'Büyüklük 6.0 ve üzeri' }
];

function formatBucketRangeLabel(
  startMs: number,
  endMs: number,
  timeRange: FilterParams['timeRange']
): string {
  try {
    const startDate = new Date(startMs);
    const endDate = new Date(endMs);
    if (timeRange === '24h') {
      const fmt = new Intl.DateTimeFormat('tr-TR', {
        timeZone: 'Europe/Istanbul',
        hour: '2-digit',
        minute: '2-digit',
        hour12: false
      });
      return `${fmt.format(startDate)}–${fmt.format(endDate)} TSİ`;
    }
    const fmt = new Intl.DateTimeFormat('tr-TR', {
      timeZone: 'Europe/Istanbul',
      day: '2-digit',
      month: 'short'
    });
    const a = fmt.format(startDate);
    const b = fmt.format(endDate);
    return a === b ? a : `${a}–${b}`;
  } catch {
    return RANGE_LABELS[timeRange];
  }
}

export const ActivitySummaryStrip: React.FC<ActivitySummaryStripProps> = ({
  items,
  timeRange,
  nowMs,
  activeTier = null,
  onSelectTier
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
    const bucketLabels = buckets.map((_, idx) => {
      if (maxTs <= 0) return RANGE_LABELS[timeRange];
      const bStart = startMs + idx * bucketWidthMs;
      const bEnd = bStart + bucketWidthMs;
      return formatBucketRangeLabel(bStart, bEnd, timeRange);
    });

    return { tiers, buckets, maxBucket, bucketLabels };
  }, [items, timeRange, nowMs]);

  if (items.length === 0) {
    return null;
  }

  const peakCount = Math.max(...stats.buckets);
  const interactive = Boolean(onSelectTier);

  const handleTierClick = (tier: Exclude<MagnitudeTierFilter, null>) => {
    if (!onSelectTier) return;
    onSelectTier(activeTier === tier ? null : tier);
  };

  return (
    <section className="activity-summary-strip" aria-label="Sismik Dağılım Özeti">
      <div className="activity-tier-row" role="group" aria-label="Büyüklük Dağılımı">
        {TIER_DEFS.map((def) => {
          const count = stats.tiers[def.id];
          const isActive = activeTier === def.id;
          if (interactive) {
            return (
              <button
                key={def.id}
                type="button"
                className={`activity-tier-pill activity-tier-btn ${def.className} ${isActive ? 'active' : ''}`}
                aria-pressed={isActive}
                aria-label={`${def.ariaLabel}: ${count} olay${isActive ? ' (aktif filtre, kaldırmak için tıklayın)' : ' — filtrelemek için tıklayın'}`}
                title={isActive ? 'Büyüklük bandı filtresini kaldır' : `${def.label} bandını filtrele (${count} olay)`}
                disabled={count === 0 && !isActive}
                onClick={() => handleTierClick(def.id)}
              >
                <span className="tier-dot" aria-hidden="true" />
                <span className="tier-label">{def.label}</span>
                <strong className="tabular-nums">{count}</strong>
              </button>
            );
          }

          return (
            <span key={def.id} className={`activity-tier-pill ${def.className}`}>
              <span className="tier-dot" aria-hidden="true" />
              <span className="tier-label">{def.label}</span>
              <strong className="tabular-nums">{count}</strong>
            </span>
          );
        })}

        {stats.tiers.gray > 0 && (
          <span className="activity-tier-pill tier-gray">
            <span className="tier-dot" aria-hidden="true" />
            <span className="tier-label">Belirsiz</span>
            <strong className="tabular-nums">{stats.tiers.gray}</strong>
          </span>
        )}
      </div>

      <div
        className="activity-sparkbars"
        role="img"
        title={`${RANGE_LABELS[timeRange]} yoğunluk — zirve ${peakCount} olay`}
        aria-label={`${RANGE_LABELS[timeRange]} zaman içi sismik yoğunluk grafiği, en yoğun dilimde ${peakCount} olay`}
      >
        {stats.buckets.map((count, idx) => {
          const pct = count === 0 ? 12 : Math.max(22, Math.round((count / stats.maxBucket) * 100));
          const rangeText = stats.bucketLabels[idx];
          const tooltipText = `${rangeText} · ${count} olay`;
          return (
            <span
              key={idx}
              className={`sparkbar-col ${count === 0 ? 'empty' : ''}`}
              style={{ height: `${pct}%` }}
              title={tooltipText}
              data-tooltip={tooltipText}
              aria-label={tooltipText}
            />
          );
        })}
      </div>
    </section>
  );
};
