import { describe, expect, it } from 'vitest';
import faultsRaw from '../assets/turkey-faults.json';
import {
  findNearestFaultFromGeoJson,
  formatUserDistance,
  getCardinalDirectionTr,
  haversineDistanceKm,
  type FaultFeatureCollection
} from './geoHelper';

const MTA_FAULTS = faultsRaw as unknown as FaultFeatureCollection;

describe('geoHelper — Haversine distance and Turkish compass bearing', () => {
  it('computes accurate Haversine distance between Istanbul and Ankara', () => {
    const km = haversineDistanceKm(41.0082, 28.9784, 39.9334, 32.8597);
    expect(km).toBeGreaterThan(340);
    expect(km).toBeLessThan(360);
  });

  it('computes Turkish 8-point cardinal directions accurately', () => {
    expect(getCardinalDirectionTr(39.0, 32.0, 41.0, 32.0)).toBe('K');
    expect(getCardinalDirectionTr(39.0, 32.0, 37.0, 32.0)).toBe('G');
    expect(getCardinalDirectionTr(39.0, 32.0, 39.0, 35.0)).toBe('D');
    expect(getCardinalDirectionTr(39.0, 32.0, 39.0, 29.0)).toBe('B');
    expect(getCardinalDirectionTr(41.0, 29.0, 38.4, 27.1)).toBe('GB');
  });

  it('formats user distance labels cleanly for near and far epicenters', () => {
    expect(formatUserDistance({ lat: 41.0, lng: 29.0 }, 41.001, 29.001).label).toBe('< 1 km');
    const far = formatUserDistance({ lat: 41.0082, lng: 28.9784 }, 38.4237, 27.1428);
    expect(far.direction).toBe('GB');
    expect(far.label).toMatch(/^~\d+ km GB$/);
  });
});

describe('geoHelper — nearest mapped MTA active fault', () => {
  it('identifies Kuzey Anadolu Fayı near Marmara / Silivri coordinates', () => {
    const nearest = findNearestFaultFromGeoJson(40.82, 28.25, MTA_FAULTS);
    expect(nearest).not.toBeNull();
    expect(nearest?.name).toContain('Kuzey Anadolu');
    expect(nearest?.distanceKm).toBeLessThan(25);
  });

  it('identifies Doğu Anadolu Fayı near Kahramanmaraş / Pazarcık coordinates', () => {
    const nearest = findNearestFaultFromGeoJson(37.48, 37.28, MTA_FAULTS);
    expect(nearest).not.toBeNull();
    expect(nearest?.zone).toContain('Doğu Anadolu');
    expect(nearest?.distanceKm).toBeLessThan(40);
  });

  it('returns null for distant coordinates outside the max distance threshold', () => {
    const nearest = findNearestFaultFromGeoJson(10.0, 10.0, MTA_FAULTS, 150);
    expect(nearest).toBeNull();
  });
});
