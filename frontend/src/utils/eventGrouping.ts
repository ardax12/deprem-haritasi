import type { EarthquakeItem } from '../types/earthquake';
import { getMagnitudeTier } from './formatters';

export type EventViewMode = 'unified' | 'all';
export type MagnitudeTierFilter = 'green' | 'yellow' | 'orange' | 'red' | null;

export interface DisplayEarthquakeItem {
  primary: EarthquakeItem;
  partner?: EarthquakeItem;
}

/**
 * Deduplicates cross-source matched AFAD + KOERI bulletin pairs into a single display record.
 * Prefers AFAD as the primary card (richer Turkish district/province naming) while preserving
 * the matched KOERI partner for side-by-side magnitude transparency.
 */
export function groupMatchedEarthquakes(items: EarthquakeItem[]): DisplayEarthquakeItem[] {
  if (items.length <= 1) {
    return items.map((item) => ({ primary: item }));
  }

  const byId = new Map<string, EarthquakeItem>();
  for (const item of items) {
    byId.set(item.id, item);
  }

  // Also map reverse references in case only one side of a matched pair carries matchedEventId
  const partnerLookup = new Map<string, string>();
  for (const item of items) {
    if (item.matchStatus === 'AUTO_MATCHED' && item.matchedEventId && byId.has(item.matchedEventId)) {
      partnerLookup.set(item.id, item.matchedEventId);
      if (!partnerLookup.has(item.matchedEventId)) {
        partnerLookup.set(item.matchedEventId, item.id);
      }
    }
  }

  const consumed = new Set<string>();
  const grouped: DisplayEarthquakeItem[] = [];

  for (const item of items) {
    if (consumed.has(item.id)) continue;

    const partnerId = partnerLookup.get(item.id);
    const partner = partnerId && !consumed.has(partnerId) ? byId.get(partnerId) : undefined;

    if (partner && partner.id !== item.id) {
      consumed.add(item.id);
      consumed.add(partner.id);

      // Prefer AFAD as primary when pairing AFAD + KOERI for cleaner Turkish location naming
      if (item.source === 'KOERI' && partner.source === 'AFAD') {
        grouped.push({ primary: partner, partner: item });
      } else {
        grouped.push({ primary: item, partner });
      }
    } else {
      consumed.add(item.id);
      grouped.push({ primary: item });
    }
  }

  return grouped;
}

export function filterByMagnitudeTier(
  items: DisplayEarthquakeItem[],
  tier: MagnitudeTierFilter
): DisplayEarthquakeItem[] {
  if (!tier) return items;
  return items.filter((entry) => getMagnitudeTier(entry.primary.magnitude?.value) === tier);
}
