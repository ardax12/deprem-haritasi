import { describe, expect, it } from 'vitest';
import type { EarthquakeItem } from '../types/earthquake';
import { filterByMagnitudeTier, groupMatchedEarthquakes } from './eventGrouping';

function makeItem(overrides: Partial<EarthquakeItem>): EarthquakeItem {
  return {
    id: 'afad:1',
    occurredAt: '2026-04-12T10:00:00Z',
    retrievedAt: '2026-04-12T10:01:00Z',
    latitude: 38.4,
    longitude: 27.1,
    depthKm: 7.0,
    magnitude: { value: 2.0, type: 'ML' },
    place: 'Kozan (Adana)',
    country: 'Türkiye',
    province: 'Adana',
    district: 'Kozan',
    neighborhood: null,
    source: 'AFAD',
    revisionStatus: 'INITIAL',
    revisionNumber: 1,
    dataQuality: [],
    ...overrides
  };
}

describe('eventGrouping', () => {
  it('merges cross-source AUTO_MATCHED pairs and prefers AFAD as primary', () => {
    const koeri = makeItem({
      id: 'koeri:10',
      source: 'KOERI',
      place: 'AKDAM-KOZAN (ADANA)',
      magnitude: { value: 2.1, type: 'ML' },
      matchStatus: 'AUTO_MATCHED',
      matchedEventId: 'afad:10'
    });
    const afad = makeItem({
      id: 'afad:10',
      source: 'AFAD',
      place: 'Kozan (Adana)',
      magnitude: { value: 2.0, type: 'ML' },
      matchStatus: 'AUTO_MATCHED',
      matchedEventId: 'koeri:10'
    });
    const unmatched = makeItem({
      id: 'afad:11',
      source: 'AFAD',
      place: 'Kırkağaç (Manisa)',
      magnitude: { value: 3.4, type: 'ML' }
    });

    const grouped = groupMatchedEarthquakes([koeri, afad, unmatched]);

    expect(grouped).toHaveLength(2);
    expect(grouped[0].primary.id).toBe('afad:10');
    expect(grouped[0].partner?.id).toBe('koeri:10');
    expect(grouped[1].primary.id).toBe('afad:11');
    expect(grouped[1].partner).toBeUndefined();
  });

  it('keeps matched item standalone when its partner is not in the loaded page', () => {
    const loneMatched = makeItem({
      id: 'koeri:99',
      source: 'KOERI',
      matchStatus: 'AUTO_MATCHED',
      matchedEventId: 'afad:missing'
    });

    const grouped = groupMatchedEarthquakes([loneMatched]);
    expect(grouped).toHaveLength(1);
    expect(grouped[0].primary.id).toBe('koeri:99');
    expect(grouped[0].partner).toBeUndefined();
  });

  it('filters grouped items by magnitude tier band', () => {
    const entries = groupMatchedEarthquakes([
      makeItem({ id: 'a', magnitude: { value: 2.4, type: 'ML' } }),
      makeItem({ id: 'b', magnitude: { value: 3.6, type: 'ML' } }),
      makeItem({ id: 'c', magnitude: { value: 5.1, type: 'Mw' } }),
      makeItem({ id: 'd', magnitude: { value: 6.3, type: 'Mw' } })
    ]);

    expect(filterByMagnitudeTier(entries, null)).toHaveLength(4);
    expect(filterByMagnitudeTier(entries, 'green').map((e) => e.primary.id)).toEqual(['a']);
    expect(filterByMagnitudeTier(entries, 'yellow').map((e) => e.primary.id)).toEqual(['b']);
    expect(filterByMagnitudeTier(entries, 'orange').map((e) => e.primary.id)).toEqual(['c']);
    expect(filterByMagnitudeTier(entries, 'red').map((e) => e.primary.id)).toEqual(['d']);
  });
});
