import { describe, expect, it, afterEach } from 'vitest';
import { render } from '@testing-library/react';
import type { EarthquakeItem } from '../types/earthquake';
import { useSeo } from './useSeo';

const SAMPLE_EVENT: EarthquakeItem = {
  id: 'afad:54321',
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
  revisionNumber: 1,
  dataQuality: []
};

function SeoHarness({
  provinceName,
  activeItem
}: {
  provinceName?: string | null;
  activeItem?: EarthquakeItem | null;
}) {
  useSeo({ provinceName, activeItem });
  return null;
}

describe('useSeo', () => {
  afterEach(() => {
    window.history.replaceState({}, '', '/');
  });

  it('preserves /deprem/:id as canonical and og:url on event permalinks', () => {
    window.history.replaceState({}, '', '/deprem/afad%3A54321');
    render(<SeoHarness activeItem={SAMPLE_EVENT} />);

    const expectedUrl = `${window.location.origin}/deprem/afad%3A54321`;
    expect(document.querySelector('link[rel="canonical"]')).toHaveAttribute('href', expectedUrl);
    expect(document.querySelector('meta[property="og:url"]')).toHaveAttribute('content', expectedUrl);
    expect(document.title).toContain('4.7');
  });

  it('keeps homepage canonical on /?event= modal routes while keeping homepage title when no modal is open', () => {
    window.history.replaceState({}, '', '/?event=afad%3A54321');
    render(<SeoHarness activeItem={SAMPLE_EVENT} />);

    const homepageUrl = `${window.location.origin}/`;
    expect(document.querySelector('link[rel="canonical"]')).toHaveAttribute('href', homepageUrl);
    expect(document.querySelector('meta[property="og:url"]')).toHaveAttribute('content', homepageUrl);

    window.history.replaceState({}, '', '/');
    render(<SeoHarness activeItem={null} />);
    expect(document.title).toContain('Türkiye Deprem İzleme');
  });

  it('sets province canonical URL on /son-depremler/:slug routes', () => {
    window.history.replaceState({}, '', '/son-depremler/izmir');
    render(<SeoHarness provinceName="İzmir" activeItem={null} />);

    const expectedUrl = `${window.location.origin}/son-depremler/izmir`;
    expect(document.querySelector('link[rel="canonical"]')).toHaveAttribute('href', expectedUrl);
    expect(document.querySelector('meta[property="og:url"]')).toHaveAttribute('content', expectedUrl);
  });
});
