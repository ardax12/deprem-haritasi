import { act, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { EarthquakeDetail, EarthquakeItem, EarthquakesResponse } from './types/earthquake';
import * as api from './services/api';
import { App } from './App';

vi.mock('./components/EarthquakeMap', () => ({
  EarthquakeMap: () => <div data-testid="mock-earthquake-map" />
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

const SAMPLE_EVENT: EarthquakeItem = {
  id: 'afad:123',
  occurredAt: '2026-04-12T10:00:00Z',
  retrievedAt: '2026-04-12T10:01:00Z',
  latitude: 41.01,
  longitude: 28.97,
  depthKm: 11.2,
  magnitude: { value: 4.1, type: 'ML' },
  place: 'Silivri (İstanbul)',
  country: 'Türkiye',
  province: 'İstanbul',
  district: 'Silivri',
  neighborhood: null,
  source: 'AFAD',
  revisionStatus: 'INITIAL',
  revisionNumber: 1,
  dataQuality: []
};

const EMPTY_LIST_RESPONSE: EarthquakesResponse = {
  items: [],
  page: { size: 200, totalElements: 0, totalPages: 0, currentPage: 0, nextCursor: null },
  freshness: { source: 'ALL', lastSuccessfulFetchAt: '2026-04-12T10:01:00Z', status: 'current' }
};

describe('App routing & deep-linking', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    window.history.replaceState({}, '', '/');

    vi.mocked(api.fetchEarthquakes).mockResolvedValue(EMPTY_LIST_RESPONSE);
    vi.mocked(api.fetchFeltSummary).mockResolvedValue({
      totalReports: 0,
      averageIntensity: 0,
      intensityCategory: '',
      dominantReaction: '',
      reportsByProvince: [],
      alreadyReportedByClient: false
    });
  });

  it('initializes province filter from /son-depremler/istanbul and clears it on popstate back to /son-depremler', async () => {
    window.history.replaceState({}, '', '/son-depremler/istanbul');

    render(<App />);

    await waitFor(() => {
      expect(api.fetchEarthquakes).toHaveBeenCalledWith(
        expect.objectContaining({ place: 'İstanbul' }),
        0,
        expect.any(Object),
        expect.any(AbortSignal)
      );
    });

    act(() => {
      window.history.replaceState({}, '', '/son-depremler');
      window.dispatchEvent(new PopStateEvent('popstate'));
    });

    await waitFor(() => {
      expect(api.fetchEarthquakes).toHaveBeenLastCalledWith(
        expect.objectContaining({ place: '' }),
        0,
        expect.any(Object),
        expect.any(AbortSignal)
      );
    });
  });

  it('opens the detail modal when visiting canonical /deprem/:id URL', async () => {
    const detail: EarthquakeDetail = {
      current: SAMPLE_EVENT,
      history: []
    };
    vi.mocked(api.fetchEarthquakeDetail).mockResolvedValue(detail);
    window.history.replaceState({}, '', '/deprem/afad%3A123');

    render(<App />);

    await waitFor(() => {
      expect(api.fetchEarthquakeDetail).toHaveBeenCalledWith('afad:123', expect.any(AbortSignal));
    });

    const dialog = await screen.findByRole('dialog');
    expect(dialog).toHaveTextContent('Silivri (İstanbul)');
  });

  it('shows a Turkish notice banner when a deep-linked earthquake cannot be found', async () => {
    vi.mocked(api.fetchEarthquakeDetail).mockRejectedValue(new Error('Detay yüklenemedi: HTTP 404'));
    window.history.replaceState({}, '', '/deprem/nonexistent-id');

    render(<App />);

    expect(
      await screen.findByText('Paylaşılan deprem kaydı bulunamadı veya arşiv süresi dolmuş olabilir.')
    ).toBeInTheDocument();
  });

  it('hydrates active filters from URL query parameters on mount', async () => {
    window.history.replaceState({}, '', '/?range=7d&minMag=3.5&source=AFAD&sort=magnitude:desc&q=Kozan');

    render(<App />);

    await waitFor(() => {
      expect(api.fetchEarthquakes).toHaveBeenCalledWith(
        expect.objectContaining({
          timeRange: '7d',
          minMagnitude: 3.5,
          source: 'AFAD',
          sortBy: 'magnitude:desc',
          place: 'Kozan'
        }),
        0,
        expect.any(Object),
        expect.any(AbortSignal)
      );
    });
  });
});
