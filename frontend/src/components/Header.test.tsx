import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { Header } from './Header';

describe('Header', () => {
  beforeEach(() => {
    localStorage.clear();
  });

  it('renders honest freshness badges for current, delayed, stale, connecting, and offline states', () => {
    const onRefresh = vi.fn();

    const { rerender } = render(
      <Header
        freshness={{ source: 'ALL', lastSuccessfulFetchAt: '2026-04-12T10:00:00Z', status: 'current' }}
        totalCount={42}
        loading={false}
        onRefresh={onRefresh}
      />
    );
    expect(screen.getByText(/Canlı \/ Güncel/)).toBeInTheDocument();

    rerender(
      <Header
        freshness={{ source: 'ALL', lastSuccessfulFetchAt: '2026-04-12T09:30:00Z', status: 'delayed' }}
        totalCount={42}
        loading={false}
        onRefresh={onRefresh}
      />
    );
    expect(screen.getByText(/Gecikmeli Veri/)).toBeInTheDocument();

    rerender(
      <Header
        freshness={{ source: 'ALL', lastSuccessfulFetchAt: '2026-04-12T08:00:00Z', status: 'stale' }}
        totalCount={42}
        loading={false}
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
        freshness={{ source: 'ALL', lastSuccessfulFetchAt: '2026-04-12T10:00:00Z', status: 'current' }}
        totalCount={42}
        loading={false}
        isOnline={false}
        onRefresh={onRefresh}
      />
    );
    expect(screen.getByText(/Çevrimdışı/)).toBeInTheDocument();
  });

  it('shows official AFAD & Kandilli disclaimer banner and persists dismissal', async () => {
    const user = userEvent.setup();
    render(<Header totalCount={10} loading={false} onRefresh={vi.fn()} />);

    expect(screen.getByRole('region', { name: 'Resmi Bilgilendirme Notu' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'AFAD' })).toHaveAttribute('href', 'https://deprem.afad.gov.tr');
    expect(screen.getByRole('link', { name: /Kandilli Rasathanesi/ })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Bilgilendirme notunu gizle' }));

    expect(screen.queryByRole('region', { name: 'Resmi Bilgilendirme Notu' })).not.toBeInTheDocument();
    expect(localStorage.getItem('deprem_disclaimer_dismissed')).toBe('true');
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
});
