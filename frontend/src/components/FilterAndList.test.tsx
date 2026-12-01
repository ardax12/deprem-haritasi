import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { FilterBar } from './FilterBar';
import { EarthquakeList } from './EarthquakeList';
import { InfoModal } from './InfoModal';
import type { EarthquakeItem, FilterParams } from '../types/earthquake';

const defaultFilters: FilterParams = {
  timeRange: '24h',
  minMagnitude: null,
  place: '',
  sortBy: 'occurredAt:desc',
  source: 'ALL'
};

function makeItem(overrides: Partial<EarthquakeItem>): EarthquakeItem {
  return {
    id: 'eq-1',
    source: 'AFAD',
    occurredAt: '2026-04-01T10:00:00Z',
    retrievedAt: '2026-04-01T10:02:00Z',
    latitude: 40.9,
    longitude: 28.9,
    depthKm: 10.5,
    magnitude: { value: 4.2, type: 'ML' },
    place: 'Marmara Denizi - İstanbul',
    country: 'Türkiye',
    province: 'İstanbul',
    district: 'Silivri',
    neighborhood: null,
    solutionQuality: 'MANUAL',
    revisionStatus: 'ACTIVE',
    revisionNumber: 1,
    dataQuality: [],
    matchStatus: 'AUTO_MATCHED',
    ...overrides
  };
}

describe('FilterBar', () => {
  it('toggles mobile filter drawer and displays active filter count', () => {
    const activeFilters: FilterParams = {
      ...defaultFilters,
      minMagnitude: 4.0,
      source: 'KOERI'
    };

    render(
      <FilterBar
        filters={activeFilters}
        onChange={vi.fn()}
        onReset={vi.fn()}
        itemsCount={5}
        totalCount={5}
      />
    );

    const toggleBtn = screen.getByRole('button', { name: /Filtrele \(2\)/ });
    expect(toggleBtn).toHaveAttribute('aria-expanded', 'false');

    fireEvent.click(toggleBtn);
    expect(toggleBtn).toHaveAttribute('aria-expanded', 'true');
    expect(document.getElementById('filter-controls-panel')).toHaveClass('filter-bar-mobile-open');
  });

  it('renders opt-in location button and denied status note without prompting automatically', () => {
    const onToggleLocation = vi.fn();
    render(
      <FilterBar
        filters={defaultFilters}
        onChange={vi.fn()}
        onReset={vi.fn()}
        itemsCount={0}
        totalCount={0}
        locationStatus="denied"
        onToggleLocation={onToggleLocation}
      />
    );

    const locBtn = screen.getByRole('button', { name: 'Konumuma Mesafe' });
    fireEvent.click(locBtn);
    expect(onToggleLocation).toHaveBeenCalledTimes(1);
    expect(screen.getByRole('status')).toHaveTextContent(/sunucuya gönderilmez/i);
  });
});

describe('EarthquakeList', () => {
  it('avoids nested interactive buttons and supports ArrowDown/ArrowUp + Enter keyboard flow', () => {
    const items = [
      makeItem({ id: 'eq-1', place: 'Silivri (İstanbul)' }),
      makeItem({ id: 'eq-2', place: 'Doğanşehir (Malatya)', province: 'Malatya', district: 'Doğanşehir' })
    ];
    const onSelect = vi.fn();
    const onOpenDetail = vi.fn();

    const { container } = render(
      <EarthquakeList
        items={items}
        selectedItem={items[0]}
        onSelect={onSelect}
        onOpenDetail={onOpenDetail}
        loading={false}
        userLocation={{ lat: 41.0082, lng: 28.9784 }}
      />
    );

    // Zero nested buttons inside buttons
    expect(container.querySelectorAll('button button')).toHaveLength(0);

    // Browser-only user distance badge renders
    expect(container.querySelectorAll('.detail-distance-badge').length).toBeGreaterThan(0);

    const firstCardBtn = container.querySelector<HTMLButtonElement>('button[data-card-index="0"]');
    const secondCardBtn = container.querySelector<HTMLButtonElement>('button[data-card-index="1"]');
    expect(firstCardBtn).not.toBeNull();
    expect(secondCardBtn).not.toBeNull();

    firstCardBtn?.focus();
    fireEvent.keyDown(firstCardBtn as HTMLButtonElement, { key: 'ArrowDown' });
    expect(document.activeElement).toBe(secondCardBtn);
    expect(onSelect).toHaveBeenCalledWith(items[1]);

    fireEvent.keyDown(secondCardBtn as HTMLButtonElement, { key: 'Enter' });
    expect(onOpenDetail).toHaveBeenCalledWith(items[1]);

    fireEvent.keyDown(secondCardBtn as HTMLButtonElement, { key: 'ArrowUp' });
    expect(document.activeElement).toBe(firstCardBtn);
    expect(onSelect).toHaveBeenCalledWith(items[0]);
  });

  it('uses onKeyboardSelect during arrow roving and unifies Space with Enter for opening details', () => {
    const items = [
      makeItem({ id: 'eq-1', place: 'Silivri (İstanbul)' }),
      makeItem({ id: 'eq-2', place: 'Doğanşehir (Malatya)', province: 'Malatya', district: 'Doğanşehir' })
    ];
    const onSelect = vi.fn();
    const onKeyboardSelect = vi.fn();
    const onOpenDetail = vi.fn();

    const { container } = render(
      <EarthquakeList
        items={items}
        selectedItem={items[0]}
        onSelect={onSelect}
        onKeyboardSelect={onKeyboardSelect}
        onOpenDetail={onOpenDetail}
        loading={false}
      />
    );

    const firstCardBtn = container.querySelector<HTMLButtonElement>('button[data-card-index="0"]');
    const secondCardBtn = container.querySelector<HTMLButtonElement>('button[data-card-index="1"]');
    expect(firstCardBtn).not.toBeNull();
    expect(secondCardBtn).not.toBeNull();

    firstCardBtn?.focus();
    fireEvent.keyDown(firstCardBtn as HTMLButtonElement, { key: 'ArrowDown' });
    expect(document.activeElement).toBe(secondCardBtn);
    expect(onKeyboardSelect).toHaveBeenCalledWith(items[1]);
    expect(onSelect).not.toHaveBeenCalled();

    fireEvent.keyDown(secondCardBtn as HTMLButtonElement, { key: ' ' });
    expect(onOpenDetail).toHaveBeenCalledWith(items[1]);
  });

  it('exposes crawlable /deprem/:id event permalinks and all 81 /son-depremler/:slug links in the DOM', () => {
    const items = [makeItem({ id: 'afad:777', place: 'Silivri (İstanbul)' })];
    const onOpenDetail = vi.fn();
    const onSelectProvinceSlug = vi.fn();

    const { container } = render(
      <EarthquakeList
        items={items}
        selectedItem={null}
        onSelect={vi.fn()}
        onOpenDetail={onOpenDetail}
        onSelectProvinceSlug={onSelectProvinceSlug}
        activeProvinceSlug="istanbul"
        loading={false}
      />
    );

    const detailLink = container.querySelector<HTMLAnchorElement>('a.btn-card-detail');
    expect(detailLink).not.toBeNull();
    expect(detailLink?.getAttribute('href')).toBe('/deprem/afad%3A777');
    fireEvent.click(detailLink as HTMLAnchorElement);
    expect(onOpenDetail).toHaveBeenCalledWith(items[0]);

    const provinceLinks = container.querySelectorAll<HTMLAnchorElement>('.province-seo-link');
    expect(provinceLinks).toHaveLength(81);

    const izmirLink = container.querySelector<HTMLAnchorElement>('a[href="/son-depremler/izmir"]');
    expect(izmirLink).not.toBeNull();
    fireEvent.click(izmirLink as HTMLAnchorElement);
    expect(onSelectProvinceSlug).toHaveBeenCalledWith('izmir');
  });
});

describe('InfoModal', () => {
  it('supports WAI-ARIA ArrowRight, ArrowLeft, Home, and End keyboard tab navigation', () => {
    render(<InfoModal isOpen={true} onClose={vi.fn()} />);

    const sourceTab = screen.getByRole('tab', { name: 'Veri & Sistem' });
    const magTab = screen.getByRole('tab', { name: 'Büyüklük Ölçekleri' });
    const safetyTab = screen.getByRole('tab', { name: 'Güvenlik Kuralları' });

    expect(sourceTab).toHaveAttribute('aria-selected', 'true');
    expect(sourceTab).toHaveAttribute('tabindex', '0');
    expect(magTab).toHaveAttribute('tabindex', '-1');

    sourceTab.focus();
    fireEvent.keyDown(sourceTab, { key: 'ArrowRight' });
    expect(magTab).toHaveAttribute('aria-selected', 'true');
    expect(document.activeElement).toBe(magTab);

    fireEvent.keyDown(magTab, { key: 'End' });
    expect(safetyTab).toHaveAttribute('aria-selected', 'true');
    expect(document.activeElement).toBe(safetyTab);

    fireEvent.keyDown(safetyTab, { key: 'Home' });
    expect(sourceTab).toHaveAttribute('aria-selected', 'true');
    expect(document.activeElement).toBe(sourceTab);

    fireEvent.keyDown(sourceTab, { key: 'ArrowLeft' });
    expect(safetyTab).toHaveAttribute('aria-selected', 'true');
    expect(document.activeElement).toBe(safetyTab);
  });
});
