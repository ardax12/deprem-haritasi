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

  it('preserves /deprem/:id as canonical, og:url, twitter:url, hreflang, and emits WebPage JSON-LD without Event', () => {
    window.history.replaceState({}, '', '/deprem/afad%3A54321');
    render(<SeoHarness activeItem={SAMPLE_EVENT} />);

    const expectedUrl = `${window.location.origin}/deprem/afad%3A54321`;
    expect(document.querySelector('link[rel="canonical"]')).toHaveAttribute('href', expectedUrl);
    expect(document.querySelector('link[rel="alternate"][hreflang="tr"]')).toHaveAttribute('href', expectedUrl);
    expect(document.querySelector('meta[property="og:url"]')).toHaveAttribute('content', expectedUrl);
    expect(document.querySelector('meta[property="og:type"]')).toHaveAttribute('content', 'article');
    expect(document.querySelector('meta[name="twitter:url"]')).toHaveAttribute('content', expectedUrl);
    expect(document.querySelector('meta[name="twitter:title"]')?.getAttribute('content')).toContain('4.7');
    expect(document.title).toContain('4.7');

    const schemaRaw = document.getElementById('schema-org-seo')?.textContent ?? '{}';
    const parsed = JSON.parse(schemaRaw) as { '@graph': Array<{ '@type': string }> };
    const types = parsed['@graph'].map((node) => node['@type']);
    expect(types).toContain('WebPage');
    expect(types).not.toContain('Event');
  });

  it('keeps homepage canonical on /?event= modal routes and emits Dataset + FAQPage on homepage', () => {
    window.history.replaceState({}, '', '/?event=afad%3A54321');
    render(<SeoHarness activeItem={SAMPLE_EVENT} />);

    const homepageUrl = `${window.location.origin}/`;
    expect(document.querySelector('link[rel="canonical"]')).toHaveAttribute('href', homepageUrl);
    expect(document.querySelector('meta[property="og:url"]')).toHaveAttribute('content', homepageUrl);

    window.history.replaceState({}, '', '/');
    render(<SeoHarness activeItem={null} />);
    expect(document.title).toContain('Türkiye Deprem İzleme');
    const schemaRaw = document.getElementById('schema-org-seo')?.textContent ?? '{}';
    expect(schemaRaw).toContain('"@type":"Dataset"');
    expect(schemaRaw).toContain('2 dakikada bir');
  });

  it('sets province canonical URL and CollectionPage schema on /son-depremler/:slug routes', () => {
    window.history.replaceState({}, '', '/son-depremler/izmir');
    render(<SeoHarness provinceName="İzmir" activeItem={null} />);

    const expectedUrl = `${window.location.origin}/son-depremler/izmir`;
    expect(document.querySelector('link[rel="canonical"]')).toHaveAttribute('href', expectedUrl);
    expect(document.querySelector('meta[property="og:url"]')).toHaveAttribute('content', expectedUrl);
    expect(document.querySelector('meta[name="twitter:url"]')).toHaveAttribute('content', expectedUrl);
    expect(document.getElementById('schema-org-seo')?.textContent).toContain('"@type":"CollectionPage"');
  });
});
