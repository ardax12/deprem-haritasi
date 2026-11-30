import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { EarthquakeItem } from '../types/earthquake';
import { ActivitySummaryStrip } from './ActivitySummaryStrip';

function makeEvent(id: string, mag: number | null, occurredAt: string): EarthquakeItem {
  return {
    id,
    occurredAt,
    retrievedAt: occurredAt,
    latitude: 38.4,
    longitude: 27.1,
    depthKm: 10,
    magnitude: mag === null ? null : { value: mag, type: 'ML' },
    place: 'İzmir',
    country: 'Türkiye',
    province: 'İzmir',
    district: null,
    neighborhood: null,
    source: 'AFAD',
    revisionStatus: 'INITIAL',
    revisionNumber: 1,
    dataQuality: []
  };
}

describe('ActivitySummaryStrip', () => {
  it('hides gracefully when there are no earthquakes', () => {
    const { container } = render(<ActivitySummaryStrip items={[]} timeRange="24h" />);
    expect(container.firstChild).toBeNull();
  });

  it('computes 4-tier double-coded magnitude counts and sparkbar accessibility label', () => {
    const now = Date.parse('2026-04-12T12:00:00Z');
    const items = [
      makeEvent('1', 2.1, '2026-04-12T11:30:00Z'),
      makeEvent('2', 2.9, '2026-04-12T11:15:00Z'),
      makeEvent('3', 3.4, '2026-04-12T08:00:00Z'),
      makeEvent('4', 4.8, '2026-04-12T04:00:00Z'),
      makeEvent('5', 6.2, '2026-04-12T01:00:00Z'),
      makeEvent('6', null, '2026-04-12T11:45:00Z')
    ];

    render(<ActivitySummaryStrip items={items} timeRange="24h" nowMs={now} />);

    expect(screen.getByRole('region', { name: 'Sismik Dağılım Özeti' })).toBeInTheDocument();
    expect(screen.getByText('<3.0').nextSibling).toHaveTextContent('2');
    expect(screen.getByText('3.0–4.4').nextSibling).toHaveTextContent('1');
    expect(screen.getByText('4.5–5.9').nextSibling).toHaveTextContent('1');
    expect(screen.getByText('≥6.0').nextSibling).toHaveTextContent('1');
    expect(screen.getByText('Belirsiz').nextSibling).toHaveTextContent('1');
    expect(
      screen.getByRole('img', { name: /Son 24s zaman içi sismik yoğunluk grafiği, en yoğun dilimde 3 olay/i })
    ).toBeInTheDocument();
  });
});
