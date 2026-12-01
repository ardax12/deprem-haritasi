import { afterEach, describe, expect, it, vi } from 'vitest';
import { computeTimeWindow, fetchEarthquakes, submitFeltReport } from './api';
import type { EarthquakesResponse, FeltReportSummary, FilterParams } from '../types/earthquake';

function mockJsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' }
  });
}

describe('api — computeTimeWindow minute quantization', () => {
  it('quantizes timestamps within the same UTC minute to identical cacheable URLs', () => {
    const early = Date.parse('2026-04-12T12:34:05.123Z');
    const late = Date.parse('2026-04-12T12:34:59.999Z');

    const w1 = computeTimeWindow('24h', early);
    const w2 = computeTimeWindow('24h', late);

    expect(w1).toEqual(w2);
    expect(w1.end).toBe('2026-04-12T12:35:00.000Z');
    expect(w1.start).toBe('2026-04-11T12:35:00.000Z');
  });

  it('computes exact windows for 3d, 7d, and 30d ranges', () => {
    const now = Date.parse('2026-04-30T10:00:10.000Z');
    const w3 = computeTimeWindow('3d', now);
    const w7 = computeTimeWindow('7d', now);
    const w30 = computeTimeWindow('30d', now);

    expect(Date.parse(w3.end) - Date.parse(w3.start)).toBe(3 * 24 * 60 * 60 * 1000);
    expect(Date.parse(w7.end) - Date.parse(w7.start)).toBe(7 * 24 * 60 * 60 * 1000);
    expect(Date.parse(w30.end) - Date.parse(w30.start)).toBe(30 * 24 * 60 * 60 * 1000);
  });
});

describe('api — fetchEarthquakes & submitFeltReport', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('builds query parameters with pageSize=200 and omits empty/ALL filters', async () => {
    const sampleResponse: EarthquakesResponse = {
      items: [],
      page: { size: 200, totalElements: 0, totalPages: 0, currentPage: 0, nextCursor: null },
      freshness: { source: 'ALL', lastSuccessfulFetchAt: '2026-04-12T12:00:00Z', status: 'current' }
    };
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(mockJsonResponse(sampleResponse));

    const filters: FilterParams = {
      timeRange: '24h',
      minMagnitude: 3.5,
      magnitudeType: 'ML',
      source: 'AFAD',
      place: '  İzmir  ',
      sortBy: 'magnitude:desc'
    };

    const window = { start: '2026-04-11T12:00:00.000Z', end: '2026-04-12T12:00:00.000Z' };
    await fetchEarthquakes(filters, 2, window);

    expect(fetchSpy).toHaveBeenCalledTimes(1);
    const [url] = fetchSpy.mock.calls[0];
    const parsed = new URL(String(url), 'http://localhost');
    expect(parsed.pathname).toBe('/api/v1/earthquakes');
    expect(parsed.searchParams.get('start')).toBe(window.start);
    expect(parsed.searchParams.get('end')).toBe(window.end);
    expect(parsed.searchParams.get('page')).toBe('2');
    expect(parsed.searchParams.get('pageSize')).toBe('200');
    expect(parsed.searchParams.get('sort')).toBe('magnitude:desc');
    expect(parsed.searchParams.get('minMagnitude')).toBe('3.5');
    expect(parsed.searchParams.get('magnitudeType')).toBe('ML');
    expect(parsed.searchParams.get('source')).toBe('AFAD');
    expect(parsed.searchParams.get('place')).toBe('İzmir');
  });

  it('omits ALL source, ALL magnitudeType, zero minMagnitude, and blank place', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      mockJsonResponse({
        items: [],
        page: { size: 200, totalElements: 0, totalPages: 0, currentPage: 0, nextCursor: null },
        freshness: { source: 'ALL', lastSuccessfulFetchAt: null, status: 'delayed' }
      })
    );

    const filters: FilterParams = {
      timeRange: '24h',
      minMagnitude: 0,
      magnitudeType: 'ALL',
      source: 'ALL',
      place: '   ',
      sortBy: 'occurredAt:desc'
    };

    await fetchEarthquakes(filters, 0, {
      start: '2026-04-11T00:00:00.000Z',
      end: '2026-04-12T00:00:00.000Z'
    });

    const parsed = new URL(String(fetchSpy.mock.calls[0][0]), 'http://localhost');
    expect(parsed.searchParams.has('minMagnitude')).toBe(false);
    expect(parsed.searchParams.has('magnitudeType')).toBe(false);
    expect(parsed.searchParams.has('source')).toBe(false);
    expect(parsed.searchParams.has('place')).toBe(false);
    expect(parsed.searchParams.has('window')).toBe(false);
  });

  it('uses canonical relative window parameter without start/end on page-0 polling when timeWindow is omitted', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      mockJsonResponse({
        items: [],
        page: { size: 200, totalElements: 0, totalPages: 0, currentPage: 0, nextCursor: null },
        freshness: { source: 'ALL', lastSuccessfulFetchAt: '2026-04-12T12:00:00Z', status: 'current' }
      })
    );

    const filters: FilterParams = {
      timeRange: '7d',
      minMagnitude: null,
      place: '',
      sortBy: 'occurredAt:desc'
    };

    await fetchEarthquakes(filters, 0);

    const parsed = new URL(String(fetchSpy.mock.calls[0][0]), 'http://localhost');
    expect(parsed.pathname).toBe('/api/v1/earthquakes');
    expect(parsed.searchParams.get('window')).toBe('7d');
    expect(parsed.searchParams.has('start')).toBe(false);
    expect(parsed.searchParams.has('end')).toBe(false);
    expect(parsed.searchParams.get('page')).toBe('0');
  });

  it('falls back to start/end without window when page > 0 and timeWindow is omitted', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      mockJsonResponse({
        items: [],
        page: { size: 200, totalElements: 0, totalPages: 0, currentPage: 1, nextCursor: null },
        freshness: { source: 'ALL', lastSuccessfulFetchAt: '2026-04-12T12:00:00Z', status: 'current' }
      })
    );

    await fetchEarthquakes({ timeRange: '3d', minMagnitude: null, place: '', sortBy: 'occurredAt:desc' }, 1);

    const parsed = new URL(String(fetchSpy.mock.calls[0][0]), 'http://localhost');
    expect(parsed.searchParams.has('window')).toBe(false);
    expect(parsed.searchParams.has('start')).toBe(true);
    expect(parsed.searchParams.has('end')).toBe(true);
    expect(parsed.searchParams.get('page')).toBe('1');
  });

  it('surfaces ProblemDetail detail message when fetchEarthquakes fails', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      mockJsonResponse({ detail: 'Zaman aralığı en fazla 90 gün olabilir.' }, 400)
    );

    await expect(
      fetchEarthquakes({ timeRange: '24h', minMagnitude: null, place: '', sortBy: 'occurredAt:desc' })
    ).rejects.toThrow('Zaman aralığı en fazla 90 gün olabilir.');
  });

  it('translates HTTP 409 duplicate felt report into Turkish message', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(mockJsonResponse({ detail: 'Duplicate' }, 409));

    await expect(
      submitFeltReport('afad:999', { feltLevel: 'MODERATE' })
    ).rejects.toThrow('Bu deprem için zaten bildirimde bulundunuz.');
  });

  it('posts felt report payload and returns parsed summary', async () => {
    const summary: FeltReportSummary = {
      totalReports: 4,
      averageIntensity: 3.5,
      intensityCategory: 'Belirgin (IV)',
      dominantReaction: 'Şaşırdı',
      reportsByProvince: [{ province: 'İzmir', count: 4, avgIntensity: 3.5 }],
      alreadyReportedByClient: true
    };
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(mockJsonResponse(summary, 201));

    const result = await submitFeltReport('afad:123', {
      feltLevel: 'MODERATE',
      province: 'İzmir',
      buildingFloor: 3
    });

    expect(result).toEqual(summary);
    expect(fetchSpy).toHaveBeenCalledWith(
      '/api/v1/earthquakes/afad%3A123/felt-reports',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ feltLevel: 'MODERATE', province: 'İzmir', buildingFloor: 3 })
      })
    );
  });
});
