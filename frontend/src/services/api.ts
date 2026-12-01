import type { EarthquakesResponse, EarthquakeDetail, SystemStatus, FilterParams, FeltReportRequest, FeltReportSummary } from '../types/earthquake';

const API_BASE = '/api/v1';

export interface TimeWindow {
  start: string;
  end: string;
}

const MINUTE_MS = 60_000;

export function computeTimeWindow(timeRange: FilterParams['timeRange'], nowMs: number = Date.now()): TimeWindow {
  // Quantize to the upcoming UTC minute boundary so all requests in the same minute share
  // identical cacheable URLs without cutting off earthquakes occurring during the current minute.
  const endMs = Math.floor(nowMs / MINUTE_MS) * MINUTE_MS + MINUTE_MS;
  let durationMs = 24 * 60 * 60 * 1000; // default 24h

  if (timeRange === '3d') {
    durationMs = 3 * 24 * 60 * 60 * 1000;
  } else if (timeRange === '7d') {
    durationMs = 7 * 24 * 60 * 60 * 1000;
  } else if (timeRange === '30d') {
    durationMs = 30 * 24 * 60 * 60 * 1000;
  }

  return {
    start: new Date(endMs - durationMs).toISOString(),
    end: new Date(endMs).toISOString()
  };
}

export async function fetchEarthquakes(
  filters: FilterParams,
  page: number = 0,
  timeWindow?: TimeWindow,
  signal?: AbortSignal
): Promise<EarthquakesResponse> {
  const query = new URLSearchParams();
  if (timeWindow) {
    query.set('start', timeWindow.start);
    query.set('end', timeWindow.end);
  } else if (page === 0) {
    // Canonical relative window URL for page-0 polling so identical URLs hit
    // browser ETag 304 Not Modified, CDN / Nginx micro-cache, and Caffeine cache.
    query.set('window', filters.timeRange);
  } else {
    const computed = computeTimeWindow(filters.timeRange);
    query.set('start', computed.start);
    query.set('end', computed.end);
  }
  query.set('page', page.toString());
  query.set('pageSize', '200');
  query.set('sort', filters.sortBy);

  if (filters.minMagnitude !== null && filters.minMagnitude !== undefined && filters.minMagnitude > 0) {
    query.set('minMagnitude', filters.minMagnitude.toString());
  }
  if (filters.magnitudeType && filters.magnitudeType !== 'ALL') {
    query.set('magnitudeType', filters.magnitudeType.trim());
  }
  if (filters.source && filters.source !== 'ALL') {
    query.set('source', filters.source.trim());
  }
  if (filters.place && filters.place.trim().length > 0) {
    query.set('place', filters.place.trim());
  }

  const res = await fetch(`${API_BASE}/earthquakes?${query.toString()}`, {
    signal,
    headers: {
      'Accept': 'application/json'
    }
  });

  if (!res.ok) {
    const errorBody = await res.json().catch(() => null);
    throw new Error(errorBody?.detail || `Sunucu hatası: HTTP ${res.status}`);
  }

  return res.json();
}

export async function fetchEarthquakeDetail(id: string, signal?: AbortSignal): Promise<EarthquakeDetail> {
  const res = await fetch(`${API_BASE}/earthquakes/${encodeURIComponent(id)}`, {
    signal,
    headers: {
      'Accept': 'application/json'
    }
  });

  if (!res.ok) {
    throw new Error(`Detay yüklenemedi: HTTP ${res.status}`);
  }

  return res.json();
}

export async function fetchStatus(): Promise<SystemStatus> {
  const res = await fetch(`${API_BASE}/status`, {
    headers: {
      'Accept': 'application/json'
    }
  });

  if (!res.ok) {
    throw new Error(`Durum sorgulanamadı: HTTP ${res.status}`);
  }

  return res.json();
}

export async function fetchFeltSummary(eventId: string, signal?: AbortSignal): Promise<FeltReportSummary> {
  const res = await fetch(`${API_BASE}/earthquakes/${encodeURIComponent(eventId)}/felt-reports/summary`, {
    headers: {
      'Accept': 'application/json'
    },
    signal
  });

  if (!res.ok) {
    throw new Error(`Hissedilme özeti yüklenemedi: HTTP ${res.status}`);
  }

  return res.json();
}

export async function submitFeltReport(eventId: string, data: FeltReportRequest): Promise<FeltReportSummary> {
  const res = await fetch(`${API_BASE}/earthquakes/${encodeURIComponent(eventId)}/felt-reports`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'Accept': 'application/json'
    },
    body: JSON.stringify(data)
  });

  if (!res.ok) {
    if (res.status === 409) {
      throw new Error('Bu deprem için zaten bildirimde bulundunuz.');
    }
    throw new Error(`Bildirim gönderilemedi: HTTP ${res.status}`);
  }

  return res.json();
}

