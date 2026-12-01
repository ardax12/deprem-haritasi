import { describe, expect, it, vi, beforeEach } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { EarthquakeDetail, EarthquakeItem } from '../types/earthquake';
import * as api from '../services/api';
import { EarthquakeDetailModal } from './EarthquakeDetailModal';

vi.mock('../services/api', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../services/api')>();
  return {
    ...actual,
    fetchEarthquakeDetail: vi.fn(),
    fetchFeltSummary: vi.fn()
  };
});

const SAMPLE_ITEM: EarthquakeItem = {
  id: 'afad:99887',
  source: 'AFAD',
  occurredAt: '2026-04-12T10:15:30Z',
  retrievedAt: '2026-04-12T10:17:00Z',
  latitude: 38.4192,
  longitude: 27.1287,
  depthKm: 9.4,
  magnitude: { value: 4.7, type: 'Mw' },
  place: 'Bornova (İzmir)',
  country: 'Türkiye',
  province: 'İzmir',
  district: 'Bornova',
  neighborhood: null,
  solutionQuality: 'MANUAL',
  revisionStatus: 'ACTIVE',
  revisionNumber: 2,
  dataQuality: []
};

describe('EarthquakeDetailModal', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.fetchFeltSummary).mockResolvedValue({
      totalReports: 0,
      averageIntensity: 0,
      intensityCategory: '',
      dominantReaction: '',
      reportsByProvince: [],
      alreadyReportedByClient: false
    });
  });

  it('keeps core item metrics, coordinates, and TSİ/UTC times visible when detail fetch fails and recovers on retry', async () => {
    const resolvedDetail: EarthquakeDetail = {
      current: SAMPLE_ITEM,
      history: [
        {
          ...SAMPLE_ITEM,
          revisionNumber: 1,
          retrievedAt: '2026-04-12T10:16:00Z',
          latitude: 38.42,
          longitude: 27.13,
          depthKm: 10.0,
          magnitude: { value: 4.5, type: 'ML' }
        },
        {
          ...SAMPLE_ITEM,
          revisionNumber: 2
        }
      ]
    };

    vi.mocked(api.fetchEarthquakeDetail)
      .mockRejectedValueOnce(new Error('Sunucu geçici olarak yanıt vermiyor'))
      .mockResolvedValueOnce(resolvedDetail);

    const user = userEvent.setup();
    render(
      <EarthquakeDetailModal
        item={SAMPLE_ITEM}
        onClose={vi.fn()}
        nowMs={Date.parse('2026-04-12T10:20:00Z')}
      />
    );

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Sunucu geçici olarak yanıt vermiyor');

    // Fallback item fields remain visible despite detail API failure
    expect(screen.getByText('4.7')).toBeInTheDocument();
    expect(screen.getByText('Mw')).toBeInTheDocument();
    expect(screen.getByText('9.4')).toBeInTheDocument();
    expect(screen.getByText('38.41920° N')).toBeInTheDocument();
    expect(screen.getByText('27.12870° E')).toBeInTheDocument();
    expect(screen.getByText('afad:99887')).toBeInTheDocument();
    expect(screen.getByText('12 Nisan 2026 13:15:30 TSİ')).toBeInTheDocument();
    expect(screen.getByText('2026-04-12 10:15:30 UTC')).toBeInTheDocument();

    // Retry recovers revision history
    await user.click(screen.getByRole('button', { name: 'Tekrar Dene' }));
    await waitFor(() => {
      expect(screen.getByText(/Revizyon Geçmişi \(2 Sürüm\)/)).toBeInTheDocument();
    });
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });
});
