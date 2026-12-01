import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import type { EarthquakeItem } from '../types/earthquake';

const mapMockState = vi.hoisted(() => ({
  shouldThrowOnConstruct: false,
  constructCalls: 0,
  removeCalls: 0
}));

vi.mock('maplibre-gl/dist/maplibre-gl-worker.mjs?url', () => ({
  default: '/mock-maplibre-worker.js'
}));

vi.mock('maplibre-gl/dist/maplibre-gl.css', () => ({}));

vi.mock('maplibre-gl', () => {
  class MockMap {
    constructor() {
      mapMockState.constructCalls += 1;
      if (mapMockState.shouldThrowOnConstruct) {
        throw new Error('WebGL context initialization failed');
      }
    }
    addControl() {
      return this;
    }
    on() {
      return this;
    }
    once() {
      return this;
    }
    off() {
      return this;
    }
    resize() {}
    flyTo() {}
    remove() {
      mapMockState.removeCalls += 1;
    }
    getSource() {
      return undefined;
    }
    getLayer() {
      return undefined;
    }
    getCanvas() {
      return { style: { cursor: '' } };
    }
  }

  class MockPopup {
    setLngLat() {
      return this;
    }
    setDOMContent() {
      return this;
    }
    addTo() {
      return this;
    }
    remove() {}
  }

  return {
    Map: MockMap,
    Popup: MockPopup,
    NavigationControl: vi.fn(function mockNavigationControl() {
      return {};
    }),
    ScaleControl: vi.fn(function mockScaleControl() {
      return {};
    }),
    AttributionControl: vi.fn(function mockAttributionControl() {
      return {};
    }),
    setWorkerUrl: vi.fn()
  };
});

import { EarthquakeMap } from './EarthquakeMap';

const SAMPLE_ITEMS: EarthquakeItem[] = [
  {
    id: 'afad:1001',
    occurredAt: '2026-04-12T10:15:30Z',
    retrievedAt: '2026-04-12T10:16:00Z',
    latitude: 38.42,
    longitude: 27.14,
    depthKm: 7.2,
    magnitude: { value: 4.5, type: 'Mw' },
    place: 'Ege Denizi - İzmir',
    country: 'Türkiye',
    province: 'İzmir',
    district: 'Urla',
    neighborhood: null,
    source: 'AFAD',
    revisionStatus: 'INITIAL',
    revisionNumber: 1,
    dataQuality: []
  }
];

describe('EarthquakeMap', () => {
  beforeEach(() => {
    mapMockState.shouldThrowOnConstruct = false;
    mapMockState.constructCalls = 0;
    mapMockState.removeCalls = 0;
    localStorage.clear();
  });

  it('renders an accessible fallback with retry when MapLibre initialization throws, and recovers on retry', async () => {
    mapMockState.shouldThrowOnConstruct = true;

    render(
      <EarthquakeMap
        items={SAMPLE_ITEMS}
        selectedItem={null}
        onSelect={vi.fn()}
        onOpenDetail={vi.fn()}
      />
    );

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(/Harita başlatılamadı/i);
    expect(mapMockState.constructCalls).toBe(1);

    // Next attempt succeeds
    mapMockState.shouldThrowOnConstruct = false;
    fireEvent.click(screen.getByRole('button', { name: /Haritayı Yeniden Dene/i }));

    await waitFor(() => {
      expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });
    expect(mapMockState.constructCalls).toBe(2);
  });

  it('renders map controls and persists the MTA fault layer toggle', () => {
    render(
      <EarthquakeMap
        items={SAMPLE_ITEMS}
        selectedItem={null}
        onSelect={vi.fn()}
        onOpenDetail={vi.fn()}
      />
    );

    const faultBtn = screen.getByRole('button', { name: /Diri Faylar/i });
    expect(faultBtn).toHaveAttribute('aria-pressed', 'false');

    fireEvent.click(faultBtn);
    expect(faultBtn).toHaveAttribute('aria-pressed', 'true');
    expect(localStorage.getItem('deprem_layer_faults')).toBe('true');
  });
});
