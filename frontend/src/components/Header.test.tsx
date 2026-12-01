import { fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as api from '../services/api';
import { Header } from './Header';

vi.mock('../services/api', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../services/api')>();
  return {
    ...actual,
    fetchStatus: vi.fn()
  };
});

describe('Header', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
  });

  it('renders honest freshness badges and degrades client-side after >20m and >60m', () => {
    const onRefresh = vi.fn();
    const fetchAt = '2026-04-12T10:00:00Z';
    const baseMs = Date.parse(fetchAt);

    const { rerender } = render(
      <Header
        freshness={{ source: 'ALL', lastSuccessfulFetchAt: fetchAt, status: 'current' }}
        totalCount={42}
        loading={false}
        nowMs={baseMs + 5 * 60_000}
        onRefresh={onRefresh}
      />
    );
    expect(screen.getByText(/Canlı \/ Güncel/)).toBeInTheDocument();

    // Server still reported 'current', but client clock moved +25 min -> delayed yellow badge
    rerender(
      <Header
        freshness={{ source: 'ALL', lastSuccessfulFetchAt: fetchAt, status: 'current' }}
        totalCount={42}
        loading={false}
        nowMs={baseMs + 25 * 60_000}
        onRefresh={onRefresh}
      />
    );
    expect(screen.getByText(/Gecikmeli Veri/)).toBeInTheDocument();

    // Client clock moved +65 min -> stale red badge
    rerender(
      <Header
        freshness={{ source: 'ALL', lastSuccessfulFetchAt: fetchAt, status: 'current' }}
        totalCount={42}
        loading={false}
        nowMs={baseMs + 65 * 60_000}
        onRefresh={onRefresh}
      />
    );
    expect(screen.getByText(/Eski Veri/)).toBeInTheDocument();

    rerender(
      <Header freshness={undefined} totalCount={0} loading={false} onRefresh={onRefresh} />
    );
    expect(screen.getByText('Bağlanıyor...')).toBeInTheDocument();

    rerender(
      <Header
        freshness={{ source: 'ALL', lastSuccessfulFetchAt: fetchAt, status: 'current' }}
        totalCount={42}
        loading={false}
        isOnline={false}
        nowMs={baseMs + 1000}
        onRefresh={onRefresh}
      />
    );
    expect(screen.getByText(/Çevrimdışı/)).toBeInTheDocument();
  });

  it('opens per-source AFAD & KOERI health popover and closes on Escape', async () => {
    vi.mocked(api.fetchStatus).mockResolvedValue({
      application: 'deprem',
      mode: 'live',
      sources: [
        {
          name: 'AFAD',
          status: 'current',
          lastSuccessfulFetchAt: '2026-04-12T10:00:00Z',
          lastAttemptAt: '2026-04-12T10:00:00Z',
          coverage: { from: '2026-04-01T00:00:00Z', to: '2026-04-12T10:00:00Z', complete: true }
        },
        {
          name: 'KOERI',
          status: 'delayed',
          lastSuccessfulFetchAt: '2026-04-12T09:30:00Z',
          lastAttemptAt: '2026-04-12T10:00:00Z',
          coverage: { from: '2026-04-10T00:00:00Z', to: '2026-04-12T09:30:00Z', complete: true }
        }
      ]
    });

    const user = userEvent.setup();
    render(
      <Header
        freshness={{ source: 'ALL', lastSuccessfulFetchAt: '2026-04-12T10:00:00Z', status: 'current' }}
        totalCount={15}
        loading={false}
        nowMs={Date.parse('2026-04-12T10:05:00Z')}
        onRefresh={vi.fn()}
      />
    );

    const trigger = screen.getByRole('button', { name: /Canlı \/ Güncel/i });
    expect(trigger).toHaveAttribute('aria-expanded', 'false');

    await user.click(trigger);

    const dialog = await screen.findByRole('dialog', { name: 'Kaynak Sağlık Durumu' });
    expect(dialog).toBeInTheDocument();
    const dialogScope = within(dialog);
    const closeBtn = dialogScope.getByRole('button', { name: 'Kaynak durum penceresini kapat' });
    await vi.waitFor(() => {
      expect(document.activeElement).toBe(closeBtn);
    });
    expect(await dialogScope.findByText('AFAD')).toBeInTheDocument();
    expect(dialogScope.getByText('Kandilli (KOERI)')).toBeInTheDocument();
    expect(dialogScope.getByText('Güncel')).toBeInTheDocument();
    expect(dialogScope.getByText('Gecikmeli')).toBeInTheDocument();

    fireEvent.keyDown(window, { key: 'Escape' });
    expect(screen.queryByRole('dialog', { name: 'Kaynak Sağlık Durumu' })).not.toBeInTheDocument();
    expect(document.activeElement).toBe(trigger);

    // Reopen and verify close button click also restores focus to trigger
    await user.click(trigger);
    const reopenedDialog = await screen.findByRole('dialog', { name: 'Kaynak Sağlık Durumu' });
    await user.click(within(reopenedDialog).getByRole('button', { name: 'Kaynak durum penceresini kapat' }));
    expect(screen.queryByRole('dialog', { name: 'Kaynak Sağlık Durumu' })).not.toBeInTheDocument();
    expect(document.activeElement).toBe(trigger);
  });

  it('collapses official AFAD & Kandilli disclaimer banner to a restorable header trigger', async () => {
    const user = userEvent.setup();
    render(<Header totalCount={10} loading={false} onRefresh={vi.fn()} />);

    const region = screen.getByRole('region', { name: 'Resmi Bilgilendirme Notu' });
    expect(region).toBeInTheDocument();
    expect(region).toHaveTextContent(/Bağımsız açık veri izleme aracıdır; resmi acil durum veya erken uyarı sistemi değildir/i);
    expect(screen.getByRole('link', { name: 'AFAD' })).toHaveAttribute('href', 'https://deprem.afad.gov.tr');
    expect(screen.getByRole('link', { name: 'Kandilli' })).toHaveAttribute('href', 'http://www.koeri.boun.edu.tr/scripts/lst0.asp');

    const collapseBtn = screen.getByRole('button', { name: 'Bilgilendirme notunu küçült' });
    expect(collapseBtn).toHaveTextContent('Küçült');
    await user.click(collapseBtn);

    expect(screen.queryByRole('region', { name: 'Resmi Bilgilendirme Notu' })).not.toBeInTheDocument();
    expect(localStorage.getItem('deprem_disclaimer_compact')).toBe('true');

    await user.click(screen.getByRole('button', { name: 'Bilgilendirme notunu genişlet' }));
    expect(screen.getByRole('region', { name: 'Resmi Bilgilendirme Notu' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'AFAD' })).toBeInTheDocument();
    expect(localStorage.getItem('deprem_disclaimer_compact')).toBe('false');
  });

  it('displays loaded/total count ratio and disables refresh while loading', async () => {
    const user = userEvent.setup();
    const onRefresh = vi.fn();

    const { rerender } = render(
      <Header itemsCount={200} totalCount={450} loading={false} onRefresh={onRefresh} />
    );

    expect(screen.getByText('200 / 450')).toBeInTheDocument();
    const refreshBtn = screen.getByRole('button', { name: 'Verileri Şimdi Yenile' });
    expect(refreshBtn).toBeEnabled();
    await user.click(refreshBtn);
    expect(onRefresh).toHaveBeenCalledTimes(1);

    rerender(<Header itemsCount={200} totalCount={450} loading={true} onRefresh={onRefresh} />);
    expect(screen.getByRole('button', { name: 'Verileri Şimdi Yenile' })).toBeDisabled();
    expect(screen.getByText('Yenileniyor...')).toBeInTheDocument();
  });

  it('defaults disclaimer to compact mode on narrow mobile viewports when no preference is stored', () => {
    const originalWidth = window.innerWidth;
    Object.defineProperty(window, 'innerWidth', { writable: true, configurable: true, value: 390 });
    try {
      render(<Header totalCount={10} loading={false} onRefresh={vi.fn()} />);
      expect(screen.queryByRole('region', { name: 'Resmi Bilgilendirme Notu' })).not.toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Bilgilendirme notunu genişlet' })).toBeInTheDocument();
    } finally {
      Object.defineProperty(window, 'innerWidth', { writable: true, configurable: true, value: originalWidth });
    }
  });
});
