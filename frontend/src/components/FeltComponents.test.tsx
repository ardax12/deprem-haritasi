import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { EarthquakeItem, FeltReportSummary } from '../types/earthquake';
import * as api from '../services/api';
import { FeltSummaryCard } from './FeltSummaryCard';
import { FeltSurveyWizard } from './FeltSurveyWizard';

vi.mock('../services/api', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../services/api')>();
  return {
    ...actual,
    fetchFeltSummary: vi.fn(),
    submitFeltReport: vi.fn()
  };
});

const SAMPLE_ITEM: EarthquakeItem = {
  id: 'afad:12345',
  occurredAt: '2026-04-12T10:00:00Z',
  retrievedAt: '2026-04-12T10:01:00Z',
  latitude: 38.42,
  longitude: 27.14,
  depthKm: 8.5,
  magnitude: { value: 4.6, type: 'ML' },
  place: 'Bornova (İzmir)',
  country: 'Türkiye',
  province: 'İzmir',
  district: 'Bornova',
  neighborhood: null,
  source: 'AFAD',
  revisionStatus: 'INITIAL',
  revisionNumber: 1,
  dataQuality: []
};

describe('FeltSummaryCard', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('transitions from loading state to empty CTA when there are no reports', async () => {
    vi.mocked(api.fetchFeltSummary).mockResolvedValue({
      totalReports: 0,
      averageIntensity: 0,
      intensityCategory: '',
      dominantReaction: '',
      reportsByProvince: [],
      alreadyReportedByClient: false
    });

    render(<FeltSummaryCard item={SAMPLE_ITEM} />);

    expect(screen.getByText('Hissedilme verileri yükleniyor...')).toBeInTheDocument();
    expect(await screen.findByText(/henüz vatandaş bildirimi girilmedi/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /İlk Bildirimi Siz Yapın/i })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Hissettiniz mi/i })).not.toBeInTheDocument();
  });

  it('renders populated EMS-98 summary, expandable provinces, and reported badge', async () => {
    const summary: FeltReportSummary = {
      totalReports: 12,
      averageIntensity: 4.2,
      intensityCategory: 'Belirgin (IV)',
      dominantReaction: 'Şaşırdı',
      reportsByProvince: [
        { province: 'İzmir', count: 9, avgIntensity: 4.4 },
        { province: 'Manisa', count: 3, avgIntensity: 3.6 }
      ],
      alreadyReportedByClient: true
    };
    vi.mocked(api.fetchFeltSummary).mockResolvedValue(summary);

    const user = userEvent.setup();
    render(<FeltSummaryCard item={SAMPLE_ITEM} />);

    expect(await screen.findByText('4.2')).toBeInTheDocument();
    expect(screen.getByText('Belirgin (IV)')).toBeInTheDocument();
    expect(screen.getByText('✓ Bildiriminiz Alındı')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Hissettiniz mi/i })).not.toBeInTheDocument();

    const toggle = screen.getByRole('button', { name: /İllere göre dağılımı gör \(2 il\)/i });
    expect(toggle).toHaveAttribute('aria-expanded', 'false');

    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByText('İzmir')).toBeInTheDocument();
    expect(screen.getByText('Manisa')).toBeInTheDocument();
  });
});

describe('FeltSurveyWizard', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('supports keyboard radio arrow selection, 3-step navigation, and successful submission', async () => {
    const expectedSummary: FeltReportSummary = {
      totalReports: 1,
      averageIntensity: 5.0,
      intensityCategory: 'Güçlü (V)',
      dominantReaction: 'Korktu',
      reportsByProvince: [{ province: 'İzmir', count: 1, avgIntensity: 5.0 }],
      alreadyReportedByClient: true
    };
    vi.mocked(api.submitFeltReport).mockResolvedValue(expectedSummary);

    const user = userEvent.setup();
    const onClose = vi.fn();
    const onSuccess = vi.fn();

    render(<FeltSurveyWizard item={SAMPLE_ITEM} onClose={onClose} onSuccess={onSuccess} />);

    expect(screen.getByText('Adım 1 / 3')).toBeInTheDocument();

    // Default selected radio is 'Belirgin' (MODERATE); ArrowDown moves to 'Güçlü' (STRONG)
    const moderateRadio = screen.getByRole('radio', { name: /^Belirgin/ });
    expect(moderateRadio).toHaveAttribute('aria-checked', 'true');
    moderateRadio.focus();
    fireEvent.keyDown(moderateRadio, { key: 'ArrowDown' });

    const strongRadio = screen.getByRole('radio', { name: /^Güçlü/ });
    expect(strongRadio).toHaveAttribute('aria-checked', 'true');

    // Step 1 -> Step 2
    await user.click(screen.getByRole('button', { name: /Devam Et/i }));
    expect(screen.getByText('Adım 2 / 3')).toBeInTheDocument();
    expect(screen.getByLabelText('Bulunduğunuz İl:')).toHaveValue('İzmir');

    // Back -> Step 1 -> Step 2 -> Step 3
    await user.click(screen.getByRole('button', { name: /Geri/i }));
    expect(screen.getByText('Adım 1 / 3')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /Devam Et/i }));
    await user.click(screen.getByRole('button', { name: /Devam Et/i }));
    expect(screen.getByText('Adım 3 / 3')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Bildirimi Tamamla/i }));

    await waitFor(() => {
      expect(api.submitFeltReport).toHaveBeenCalledWith(
        'afad:12345',
        expect.objectContaining({
          feltLevel: 'STRONG',
          province: 'İzmir',
          district: 'Bornova'
        })
      );
      expect(onSuccess).toHaveBeenCalledWith(expectedSummary);
    });
  });

  it('closes on capture-phase Escape without triggering parent modal Escape listener', () => {
    const onClose = vi.fn();
    const parentEscapeSpy = vi.fn();
    const parentListener = (e: KeyboardEvent) => {
      if (e.key === 'Escape') parentEscapeSpy();
    };
    window.addEventListener('keydown', parentListener, false);

    try {
      render(<FeltSurveyWizard item={SAMPLE_ITEM} onClose={onClose} onSuccess={vi.fn()} />);
      fireEvent.keyDown(window, { key: 'Escape' });

      expect(onClose).toHaveBeenCalledTimes(1);
      expect(parentEscapeSpy).not.toHaveBeenCalled();
    } finally {
      window.removeEventListener('keydown', parentListener, false);
    }
  });

  it('renders an alert banner when submission fails', async () => {
    vi.mocked(api.submitFeltReport).mockRejectedValue(
      new Error('Bu deprem için zaten bildirimde bulundunuz.')
    );

    const user = userEvent.setup();
    render(<FeltSurveyWizard item={SAMPLE_ITEM} onClose={vi.fn()} onSuccess={vi.fn()} />);

    await user.click(screen.getByRole('button', { name: /Devam Et/i }));
    await user.click(screen.getByRole('button', { name: /Devam Et/i }));
    await user.click(screen.getByRole('button', { name: /Bildirimi Tamamla/i }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Bu deprem için zaten bildirimde bulundunuz.');
  });

  it('normalizes KOERI uppercase ASCII province names and advances instead of submitting on Step 2 Enter', async () => {
    const koeriItem: EarthquakeItem = {
      ...SAMPLE_ITEM,
      id: 'koeri:77889',
      source: 'KOERI',
      province: 'KAHRAMANMARAS',
      district: 'PAZARCIK'
    };

    const user = userEvent.setup();
    render(<FeltSurveyWizard item={koeriItem} onClose={vi.fn()} onSuccess={vi.fn()} />);

    await user.click(screen.getByRole('button', { name: /Devam Et/i }));
    expect(screen.getByText('Adım 2 / 3')).toBeInTheDocument();
    expect(document.activeElement).toHaveClass('felt-step-panel');
    expect(screen.getByLabelText('Bulunduğunuz İl:')).toHaveValue('Kahramanmaraş');

    const districtInput = screen.getByLabelText('İlçe / Semt (İsteğe bağlı):');
    await user.click(districtInput);
    await user.keyboard('{Enter}');

    expect(api.submitFeltReport).not.toHaveBeenCalled();
    expect(screen.getByText('Adım 3 / 3')).toBeInTheDocument();
    expect(document.activeElement).toHaveClass('felt-step-panel');
  });
});
