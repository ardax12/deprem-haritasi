import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { EarthquakeItem, EarthquakesResponse } from './types/earthquake';
import * as api from './services/api';
import { App } from './App';

vi.mock('./components/EarthquakeMap', () => ({
  EarthquakeMap: ({ items }: { items: EarthquakeItem[] }) => (
    <div data-testid="mock-earthquake-map" data-item-count={items.length}>
      {items.map((item) => (
        <span key={item.id} data-testid="mock-map-marker">
          {item.place}
        </span>
      ))}
    </div>
  )
}));

vi.mock('./services/api', async (importOriginal) => {
  const actual = await importOriginal<typeof import('./services/api')>();
  return {
    ...actual,
    fetchEarthquakes: vi.fn(),
    fetchEarthquakeDetail: vi.fn(),
    fetchFeltSummary: vi.fn(),
    submitFeltReport: vi.fn()
  };
});

function makeEvent(index: number, overrides: Partial<EarthquakeItem> = {}): EarthquakeItem {
  const minute = String(index % 60).padStart(2, '0');
  const hour = String(Math.floor(index / 60) % 24).padStart(2, '0');
  return {
    id: `afad:${1000 + index}`,
    occurredAt: `2026-04-12T${hour}:${minute}:00Z`,
    retrievedAt: '2026-04-12T10:01:00Z',
    latitude: 40.9 + index * 0.001,
    longitude: 28.9 + index * 0.001,
    depthKm: 10.5,
    magnitude: { value: 3.2, type: 'ML' },
    place: `Olay-${index} (İstanbul)`,
    country: 'Türkiye',
    province: 'İstanbul',
    district: `İlçe-${index}`,
    neighborhood: null,
    source: 'AFAD',
    revisionStatus: 'INITIAL',
    revisionNumber: 1,
    dataQuality: [],
    ...overrides
  };
}

function makeResponse(
  items: EarthquakeItem[],
  pageOverrides: Partial<EarthquakesResponse['page']> = {}
): EarthquakesResponse {
  return {
    items,
    page: {
      size: 200,
      totalElements: items.length,
      totalPages: items.length > 0 ? 1 : 0,
      currentPage: 0,
      nextCursor: null,
      ...pageOverrides
    },
    freshness: {
      source: 'ALL',
      lastSuccessfulFetchAt: '2026-04-12T10:01:00Z',
      status: 'current'
    }
  };
}

const DEFAULT_FILTER_KEY = JSON.stringify({
  t: '24h',
  m: null,
  p: '',
  s: 'ALL',
  o: 'occurredAt:desc'
});

describe('App filter failure and offline snapshot recovery', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    window.history.replaceState({}, '', '/');

    vi.mocked(api.fetchFeltSummary).mockResolvedValue({
      totalReports: 0,
      averageIntensity: 0,
      intensityCategory: '',
      dominantReaction: '',
      reportsByProvince: [],
      alreadyReportedByClient: false
    });
  });

  it('clears previous province results on map and list when switching provinces fails without a matching snapshot', async () => {
    window.history.replaceState({}, '', '/son-depremler/istanbul');
    const istanbulEvent = makeEvent(1, {
      id: 'afad:ist-1',
      place: 'Silivri (İstanbul)',
      province: 'İstanbul',
      district: 'Silivri'
    });

    vi.mocked(api.fetchEarthquakes)
      .mockResolvedValueOnce(makeResponse([istanbulEvent]))
      .mockRejectedValueOnce(new Error('Failed to fetch'));

    render(<App />);

    expect((await screen.findAllByText(/Silivri/i)).length).toBeGreaterThan(0);
    expect(screen.getByTestId('mock-earthquake-map')).toHaveAttribute('data-item-count', '1');

    const placeInput = screen.getByLabelText('Yer / Bölge Arama');
    fireEvent.change(placeInput, { target: { value: 'İzmir' } });
    fireEvent.keyDown(placeInput, { key: 'Enter' });

    const alerts = await screen.findAllByRole('alert');
    expect(alerts.some((el) => el.textContent?.includes('Failed to fetch'))).toBe(true);
    expect(screen.queryByText(/Silivri/i)).not.toBeInTheDocument();
    expect(screen.getByTestId('mock-earthquake-map')).toHaveAttribute('data-item-count', '0');
  });

  it('retains currently displayed rows when refreshing the same filter fails', async () => {
    window.history.replaceState({}, '', '/son-depremler/istanbul');
    const istanbulEvent = makeEvent(1, {
      id: 'afad:ist-1',
      place: 'Silivri (İstanbul)',
      province: 'İstanbul',
      district: 'Silivri'
    });

    vi.mocked(api.fetchEarthquakes)
      .mockResolvedValueOnce(makeResponse([istanbulEvent]))
      .mockRejectedValueOnce(new Error('Ağ zaman aşımı'));

    render(<App />);

    expect((await screen.findAllByText(/Silivri/i)).length).toBeGreaterThan(0);

    // Clear snapshot so retention must come from matching displayedFilterKeyRef
    localStorage.clear();

    const refreshBtn = screen.getByRole('button', { name: /yenile/i });
    fireEvent.click(refreshBtn);

    expect(await screen.findByRole('alert')).toHaveTextContent('Ağ zaman aşımı');
    expect(screen.getAllByText(/Silivri/i).length).toBeGreaterThan(0);
    expect(screen.getByTestId('mock-earthquake-map')).toHaveAttribute('data-item-count', '1');
  });

  it('saves the full fetched page and timeWindow in the offline snapshot instead of truncating to 50 items', async () => {
    const firstPageItems = Array.from({ length: 65 }, (_, idx) => makeEvent(idx + 1));
    vi.mocked(api.fetchEarthquakes).mockResolvedValueOnce(
      makeResponse(firstPageItems, { size: 200, totalElements: 65, totalPages: 1, currentPage: 0 })
    );

    render(<App />);

    expect((await screen.findAllByText(/Olay-65/i)).length).toBeGreaterThan(0);

    const rawSnapshot = localStorage.getItem('deprem_last_snapshot');
    expect(rawSnapshot).not.toBeNull();
    const parsed = JSON.parse(rawSnapshot ?? '{}') as {
      items?: EarthquakeItem[];
      truncated?: boolean;
      timeWindow?: { start?: string; end?: string };
    };
    expect(parsed.items).toHaveLength(65);
    expect(parsed.truncated).toBe(false);
    expect(typeof parsed.timeWindow?.start).toBe('string');
    expect(typeof parsed.timeWindow?.end).toBe('string');
  });

  it('reloads page 0 before requesting page 1 when recovering from a truncated 50-item snapshot', async () => {
    const snapshotItems = Array.from({ length: 50 }, (_, idx) => makeEvent(idx + 1));
    localStorage.setItem(
      'deprem_last_snapshot',
      JSON.stringify({
        filterKey: DEFAULT_FILTER_KEY,
        items: snapshotItems,
        page: { size: 200, totalElements: 250, totalPages: 2, currentPage: 0, nextCursor: null },
        freshness: { source: 'ALL', lastSuccessfulFetchAt: '2026-04-12T10:01:00Z', status: 'current' },
        timestamp: Date.now()
      })
    );

    const fullPageZeroItems = Array.from({ length: 200 }, (_, idx) => makeEvent(idx + 1));
    const pageOneItems = Array.from({ length: 50 }, (_, idx) => makeEvent(201 + idx));

    vi.mocked(api.fetchEarthquakes)
      .mockRejectedValueOnce(new Error('Çevrimdışı'))
      .mockResolvedValueOnce(
        makeResponse(fullPageZeroItems, { size: 200, totalElements: 250, totalPages: 2, currentPage: 0 })
      )
      .mockResolvedValueOnce(
        makeResponse(pageOneItems, { size: 200, totalElements: 250, totalPages: 2, currentPage: 1 })
      );

    render(<App />);

    // Snapshot restored with 50 items while offline
    expect(await screen.findByRole('alert')).toHaveTextContent('Çevrimdışı');
    expect(screen.getByTestId('mock-earthquake-map')).toHaveAttribute('data-item-count', '50');
    expect(screen.queryByText(/Olay-150/i)).not.toBeInTheDocument();

    // First click after reconnecting must reload page 0 so records 51-200 are never skipped
    const loadMoreBtn = screen.getByRole('button', { name: /Daha Fazla Olay Yükle/i });
    fireEvent.click(loadMoreBtn);

    await waitFor(() => {
      expect(api.fetchEarthquakes).toHaveBeenNthCalledWith(
        2,
        expect.any(Object),
        0,
        undefined,
        expect.any(AbortSignal)
      );
    });
    expect(await screen.findByTestId('mock-earthquake-map')).toHaveAttribute('data-item-count', '200');
    expect(screen.getAllByText(/Olay-150/i).length).toBeGreaterThan(0);

    // Second click now advances to page 1 and appends records 201-250
    const nextLoadMoreBtn = screen.getByRole('button', { name: /Daha Fazla Olay Yükle/i });
    fireEvent.click(nextLoadMoreBtn);

    await waitFor(() => {
      expect(api.fetchEarthquakes).toHaveBeenNthCalledWith(
        3,
        expect.any(Object),
        1,
        expect.any(Object),
        expect.any(AbortSignal)
      );
    });
    expect(await screen.findByTestId('mock-earthquake-map')).toHaveAttribute('data-item-count', '250');
    expect(screen.getAllByText(/Olay-250/i).length).toBeGreaterThan(0);
  });

  it('reloads page 0 on truncated single-page snapshots where totalPages is 1', async () => {
    const snapshotItems = Array.from({ length: 50 }, (_, idx) => makeEvent(idx + 1));
    localStorage.setItem(
      'deprem_last_snapshot',
      JSON.stringify({
        filterKey: DEFAULT_FILTER_KEY,
        items: snapshotItems,
        page: { size: 200, totalElements: 120, totalPages: 1, currentPage: 0, nextCursor: null },
        freshness: { source: 'ALL', lastSuccessfulFetchAt: '2026-04-12T10:01:00Z', status: 'current' },
        truncated: true,
        timestamp: Date.now()
      })
    );

    const fullPageItems = Array.from({ length: 120 }, (_, idx) => makeEvent(idx + 1));
    vi.mocked(api.fetchEarthquakes)
      .mockRejectedValueOnce(new Error('Çevrimdışı'))
      .mockResolvedValueOnce(
        makeResponse(fullPageItems, { size: 200, totalElements: 120, totalPages: 1, currentPage: 0 })
      );

    render(<App />);

    expect(await screen.findByRole('alert')).toHaveTextContent('Çevrimdışı');
    expect(screen.getByTestId('mock-earthquake-map')).toHaveAttribute('data-item-count', '50');

    const loadMoreBtn = screen.getByRole('button', { name: /Daha Fazla Olay Yükle/i });
    fireEvent.click(loadMoreBtn);

    await waitFor(() => {
      expect(api.fetchEarthquakes).toHaveBeenNthCalledWith(
        2,
        expect.any(Object),
        0,
        undefined,
        expect.any(AbortSignal)
      );
    });
    expect(await screen.findByTestId('mock-earthquake-map')).toHaveAttribute('data-item-count', '120');
  });

  it('preserves the displayed timeWindow for Load more when a refresh across a minute boundary fails', async () => {
    const initialNow = Date.parse('2026-04-12T10:00:10Z');
    const laterNow = Date.parse('2026-04-12T10:03:10Z');
    const expectedOriginalWindow = api.computeTimeWindow('24h', initialNow);
    const expectedRefreshWindow = api.computeTimeWindow('24h', laterNow);
    expect(expectedRefreshWindow.end).not.toBe(expectedOriginalWindow.end);

    let currentNow = initialNow;
    const nowSpy = vi.spyOn(Date, 'now').mockImplementation(() => currentNow);

    try {
      const pageZeroItems = Array.from({ length: 200 }, (_, idx) => makeEvent(idx + 1));
      const pageOneItems = Array.from({ length: 20 }, (_, idx) => makeEvent(201 + idx));

      vi.mocked(api.fetchEarthquakes)
        .mockResolvedValueOnce(
          makeResponse(pageZeroItems, { size: 200, totalElements: 220, totalPages: 2, currentPage: 0 })
        )
        .mockRejectedValueOnce(new Error('Geçici sunucu hatası'))
        .mockResolvedValueOnce(
          makeResponse(pageOneItems, { size: 200, totalElements: 220, totalPages: 2, currentPage: 1 })
        );

      render(<App />);

      expect(await screen.findByTestId('mock-earthquake-map')).toHaveAttribute('data-item-count', '200');
      expect(api.fetchEarthquakes).toHaveBeenNthCalledWith(
        1,
        expect.any(Object),
        0,
        undefined,
        expect.any(AbortSignal)
      );

      // Advance clock across a minute boundary and trigger a refresh that fails
      currentNow = laterNow;
      fireEvent.click(screen.getByRole('button', { name: /yenile/i }));

      expect(await screen.findByRole('alert')).toHaveTextContent('Geçici sunucu hatası');
      expect(api.fetchEarthquakes).toHaveBeenNthCalledWith(
        2,
        expect.any(Object),
        0,
        undefined,
        expect.any(AbortSignal)
      );

      // Load more must continue paginating with the original page-0 window, not the failed refresh window
      fireEvent.click(screen.getByRole('button', { name: /Daha Fazla Olay Yükle/i }));

      await waitFor(() => {
        expect(api.fetchEarthquakes).toHaveBeenNthCalledWith(
          3,
          expect.any(Object),
          1,
          expectedOriginalWindow,
          expect.any(AbortSignal)
        );
      });
      expect(await screen.findByTestId('mock-earthquake-map')).toHaveAttribute('data-item-count', '220');
    } finally {
      nowSpy.mockRestore();
    }
  });

  it('keeps Load more available when a prepended deep-linked event brings items.length up to totalElements', async () => {
    window.history.replaceState({}, '', '/deprem/afad%3Aoutside-filter');

    const outsideEvent = makeEvent(999, {
      id: 'afad:outside-filter',
      place: 'Tuşba (Van)',
      province: 'Van',
      district: 'Tuşba'
    });
    const pageZeroItems = Array.from({ length: 200 }, (_, idx) => makeEvent(idx + 1));
    const pageOneItems = [makeEvent(201)];

    vi.mocked(api.fetchEarthquakeDetail).mockResolvedValueOnce({
      current: outsideEvent,
      history: []
    });
    vi.mocked(api.fetchEarthquakes)
      .mockResolvedValueOnce(
        makeResponse(pageZeroItems, { size: 200, totalElements: 201, totalPages: 2, currentPage: 0 })
      )
      .mockResolvedValueOnce(
        makeResponse(pageOneItems, { size: 200, totalElements: 201, totalPages: 2, currentPage: 1 })
      );

    render(<App />);

    // Both page 0 (200 items) and deep-linked event (+1 = 201 items) are loaded, matching totalElements=201
    await waitFor(() => {
      expect(screen.getByTestId('mock-earthquake-map')).toHaveAttribute('data-item-count', '201');
    });

    // Load more must STILL be visible because API metadata says page 1 of 2 remains unread
    const loadMoreBtn = screen.getByRole('button', { name: /Daha Fazla Olay Yükle/i });
    fireEvent.click(loadMoreBtn);

    await waitFor(() => {
      expect(api.fetchEarthquakes).toHaveBeenNthCalledWith(
        2,
        expect.any(Object),
        1,
        expect.any(Object),
        expect.any(AbortSignal)
      );
    });

    expect(await screen.findByTestId('mock-earthquake-map')).toHaveAttribute('data-item-count', '202');
    expect(screen.getAllByText(/Olay-201/i).length).toBeGreaterThan(0);
    expect(screen.queryByRole('button', { name: /Daha Fazla Olay Yükle/i })).not.toBeInTheDocument();
  });
});
