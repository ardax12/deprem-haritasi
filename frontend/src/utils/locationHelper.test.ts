import { describe, expect, it } from 'vitest';
import { TURKISH_PROVINCES, findProvinceByName, findProvinceBySlug } from '../data/provinces';
import type { EarthquakeItem } from '../types/earthquake';
import { parseItemLocation } from './locationHelper';

function makeItem(overrides: Partial<EarthquakeItem>): EarthquakeItem {
  return {
    id: 'afad:1',
    occurredAt: '2026-04-12T10:00:00Z',
    retrievedAt: '2026-04-12T10:01:00Z',
    latitude: 38.4,
    longitude: 27.1,
    depthKm: 7.0,
    magnitude: { value: 3.8, type: 'ML' },
    place: null,
    country: 'Türkiye',
    province: null,
    district: null,
    neighborhood: null,
    source: 'AFAD',
    revisionStatus: 'INITIAL',
    revisionNumber: 1,
    dataQuality: [],
    ...overrides
  };
}

describe('provinces — 81 Turkish province definitions and lookup', () => {
  it('contains all 81 unique plates and slugs', () => {
    expect(TURKISH_PROVINCES).toHaveLength(81);
    const plates = new Set(TURKISH_PROVINCES.map((p) => p.plate));
    const slugs = new Set(TURKISH_PROVINCES.map((p) => p.slug));
    expect(plates.size).toBe(81);
    expect(slugs.size).toBe(81);
  });

  it('finds provinces by slug case-insensitively', () => {
    expect(findProvinceBySlug('istanbul')?.name).toBe('İstanbul');
    expect(findProvinceBySlug('  CANAKKALE ')?.plate).toBe(17);
    expect(findProvinceBySlug('atlantis')).toBeUndefined();
  });

  it('matches Turkish diacritics, ASCII spellings, and common city aliases', () => {
    expect(findProvinceByName('İzmir')?.slug).toBe('izmir');
    expect(findProvinceByName('izmir')?.slug).toBe('izmir');
    expect(findProvinceByName('Iğdır')?.plate).toBe(76);
    expect(findProvinceByName('igdir')?.plate).toBe(76);
    expect(findProvinceByName('Şırnak')?.plate).toBe(73);
    expect(findProvinceByName('Çanakkale')?.plate).toBe(17);

    expect(findProvinceByName('antep')?.name).toBe('Gaziantep');
    expect(findProvinceByName('maraş')?.name).toBe('Kahramanmaraş');
    expect(findProvinceByName('urfa')?.name).toBe('Şanlıurfa');
    expect(findProvinceByName('izmit')?.name).toBe('Kocaeli');
  });
});

describe('locationHelper — parseItemLocation', () => {
  it('uses backend-classified displayLocation and environment when provided', () => {
    const parsed = parseItemLocation(
      makeItem({
        place: 'Ege Denizi - [12.5 km] Karaburun (İzmir)',
        environment: 'offshore',
        displayLocation: 'Ege Denizi (Karaburun açıkları)',
        nearestSettlement: 'Karaburun (İzmir)',
        distanceToCoastKm: 12.5
      })
    );

    expect(parsed.environment).toBe('offshore');
    expect(parsed.isOffshore).toBe(true);
    expect(parsed.displayTitle).toBe('Ege Denizi (Karaburun açıkları)');
    expect(parsed.distanceKm).toBe(12.5);
  });

  it('parses bracketed offshore, lake, and cross-border formats', () => {
    const offshore = parseItemLocation(
      makeItem({ place: 'Ege Denizi - [15,4 km] Çeşme (İzmir)' })
    );
    expect(offshore.environment).toBe('offshore');
    expect(offshore.isOffshore).toBe(true);
    expect(offshore.distanceKm).toBe(15.4);
    expect(offshore.nearestSettlement).toBe('Çeşme (İzmir)');

    const lake = parseItemLocation(
      makeItem({ place: 'Van Gölü - [4.2 km] Tuşba (Van)' })
    );
    expect(lake.environment).toBe('lake');
    expect(lake.isLake).toBe(true);
    expect(lake.displayTitle).toContain('kıyısına');

    const crossBorder = parseItemLocation(
      makeItem({ place: 'İran - [22 km] Başkale (Van)' })
    );
    expect(crossBorder.environment).toBe('cross_border');
    expect(crossBorder.isCrossBorder).toBe(true);
    expect(crossBorder.displayTitle).toContain('sınırında');
  });

  it('distinguishes open sea from Denizli land locations', () => {
    const sea = parseItemLocation(makeItem({ place: 'Akdeniz' }));
    expect(sea.environment).toBe('offshore');
    expect(sea.displayTitle).toBe('Akdeniz (Açık Deniz)');

    const denizli = parseItemLocation(
      makeItem({ place: 'Pamukkale (Denizli)', province: 'Denizli', district: 'Pamukkale' })
    );
    expect(denizli.environment).toBe('land');
    expect(denizli.isOffshore).toBe(false);
    expect(denizli.displayTitle).toBe('Pamukkale (Denizli)');
  });

  it('normalizes ALL-CAPS Kandilli place strings to clean title case while preserving mixed-case AFAD titles', () => {
    const kandilliIzmir = parseItemLocation(
      makeItem({ source: 'KOERI', place: 'KALEMKOY-KINIK (IZMIR)' })
    );
    expect(kandilliIzmir.displayTitle).toBe('Kalemkoy-Kinik (İzmir)');

    const kandilliAdana = parseItemLocation(
      makeItem({ source: 'KOERI', place: 'AKDAM-KOZAN (ADANA)' })
    );
    expect(kandilliAdana.displayTitle).toBe('Akdam-Kozan (Adana)');

    const kandilliSea = parseItemLocation(
      makeItem({ source: 'KOERI', place: 'EGE DENIZI' })
    );
    expect(kandilliSea.displayTitle).toBe('Ege Denizi (Açık Deniz)');

    const afadMixed = parseItemLocation(
      makeItem({ source: 'AFAD', place: 'Kırkağaç (Manisa)' })
    );
    expect(afadMixed.displayTitle).toBe('Kırkağaç (Manisa)');
  });
});
