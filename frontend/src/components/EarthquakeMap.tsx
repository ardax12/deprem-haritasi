import React, { useEffect, useRef, useCallback, useState } from 'react';
import { Map, Popup, NavigationControl, ScaleControl, AttributionControl, setWorkerUrl } from 'maplibre-gl';
import type { StyleSpecification, GeoJSONSource } from 'maplibre-gl';
import maplibreWorkerUrl from 'maplibre-gl/dist/maplibre-gl-worker.mjs?url';
import type { Feature, Point, FeatureCollection } from 'geojson';
import 'maplibre-gl/dist/maplibre-gl.css';
import type { EarthquakeItem } from '../types/earthquake';
import type { ProvinceData } from '../data/provinces';
import turkishDarkStyleJson from '../assets/turkish-dark-style.json';
import { parseItemLocation } from '../utils/locationHelper';
import {
  formatDepth,
  formatMagnitudeCompact,
  formatMagnitudeWithScale,
  formatSolutionQuality,
  formatSourceFullLabel,
  formatSourceLabel,
  formatTsiWithUtc
} from '../utils/formatters';
import { IconAlertTriangle, IconResetView } from './Icons';

setWorkerUrl(maplibreWorkerUrl);
const turkishDarkStyle = turkishDarkStyleJson as unknown as StyleSpecification;
const DEFAULT_MAP_CENTER: [number, number] = [35.2433, 38.9637];
const DEFAULT_MAP_ZOOM = 5.5;

let cachedFaultsGeoJson: FeatureCollection | null = null;
async function loadFaultsGeoJson(): Promise<FeatureCollection> {
  if (cachedFaultsGeoJson) return cachedFaultsGeoJson;
  const mod = await import('../assets/turkey-faults.json');
  cachedFaultsGeoJson = (mod.default ?? mod) as unknown as FeatureCollection;
  return cachedFaultsGeoJson;
}

function prefersReducedMotion(): boolean {
  return (
    typeof window !== 'undefined' &&
    typeof window.matchMedia === 'function' &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  );
}

interface FaultFeatureProps {
  name?: string;
  zone?: string;
  type?: string;
}

interface EarthquakeMapProps {
  items: EarthquakeItem[];
  selectedItem: EarthquakeItem | null;
  activeProvince?: ProvinceData | null;
  isVisible?: boolean;
  onSelect: (item: EarthquakeItem) => void;
  onOpenDetail: (item: EarthquakeItem) => void;
}

interface EarthquakeMapCanvasProps extends EarthquakeMapProps {
  onRetryMap: () => void;
}

const EarthquakeMapCanvas: React.FC<EarthquakeMapCanvasProps> = ({
  items,
  selectedItem,
  activeProvince,
  isVisible,
  onSelect,
  onOpenDetail,
  onRetryMap
}) => {
  const mapContainerRef = useRef<HTMLDivElement>(null);
  const mapRef = useRef<Map | null>(null);
  const styleReadyRef = useRef<boolean>(false);
  const popupRef = useRef<Popup | null>(null);
  const faultPopupRef = useRef<Popup | null>(null);
  const shareResetTimerRef = useRef<number | null>(null);
  const [mapError, setMapError] = useState<string | null>(null);

  const [showFaults, setShowFaults] = useState<boolean>(() => {
    try {
      return typeof window !== 'undefined' && localStorage.getItem('deprem_layer_faults') === 'true';
    } catch {
      return false;
    }
  });
  const showFaultsRef = useRef<boolean>(showFaults);
  useEffect(() => {
    showFaultsRef.current = showFaults;
  }, [showFaults]);

  const toggleFaults = () => {
    const nextVal = !showFaults;
    setShowFaults(nextVal);
    try {
      if (typeof window !== 'undefined') {
        localStorage.setItem('deprem_layer_faults', String(nextVal));
      }
    } catch {
      // Ignore storage failures in restricted contexts
    }
  };

  const selectedItemRef = useRef<EarthquakeItem | null>(selectedItem);
  const itemsRef = useRef<EarthquakeItem[]>(items);
  const onSelectRef = useRef(onSelect);
  const onOpenDetailRef = useRef(onOpenDetail);

  useEffect(() => {
    selectedItemRef.current = selectedItem;
    itemsRef.current = items;
    onSelectRef.current = onSelect;
    onOpenDetailRef.current = onOpenDetail;
  }, [selectedItem, items, onSelect, onOpenDetail]);

  const clearShareTimer = useCallback(() => {
    if (shareResetTimerRef.current !== null) {
      window.clearTimeout(shareResetTimerRef.current);
      shareResetTimerRef.current = null;
    }
  }, []);

  const displayFaultPopup = useCallback((props: FaultFeatureProps, lngLat: [number, number], mapInstance: Map) => {
    if (popupRef.current) {
      popupRef.current.remove();
      popupRef.current = null;
    }
    if (faultPopupRef.current) {
      faultPopupRef.current.remove();
      faultPopupRef.current = null;
    }

    const typeDesc = props.type === 'STRIKE_SLIP'
      ? 'Doğrultu Atımlı Fay (Yanal Öteleme)'
      : props.type === 'NORMAL'
      ? 'Normal / Açılma Fayı (Graben Çöküntüsü)'
      : props.type === 'THRUST'
      ? 'Ters / Bindirme Fayı (Sıkışma Kuşağı)'
      : 'Aktif Fay';

    const typeColor = props.type === 'STRIKE_SLIP' ? '#f87171' : props.type === 'NORMAL' ? '#f59e0b' : '#38bdf8';

    const popupContent = document.createElement('div');
    popupContent.className = 'fault-popup-card';

    const header = document.createElement('div');
    header.className = 'fault-popup-header';

    const pill = document.createElement('span');
    pill.className = 'fault-kinematics-pill';
    pill.style.backgroundColor = `${typeColor}22`;
    pill.style.color = typeColor;
    pill.style.border = `1px solid ${typeColor}55`;
    pill.textContent = props.type === 'STRIKE_SLIP' ? 'Doğrultu Atımlı' : props.type === 'NORMAL' ? 'Normal / Graben' : 'Bindirme / Ters';
    header.appendChild(pill);

    const badgeTitle = document.createElement('div');
    badgeTitle.className = 'fault-badge-title';
    badgeTitle.textContent = props.name || 'Diri Fay Segmenti';
    header.appendChild(badgeTitle);

    const badgeZone = document.createElement('div');
    badgeZone.className = 'fault-badge-zone';
    badgeZone.textContent = props.zone || 'Türkiye Diri Fay Kuşağı';
    header.appendChild(badgeZone);
    popupContent.appendChild(header);

    const row1 = document.createElement('div');
    row1.className = 'fault-popup-row';
    const label1 = document.createElement('span');
    label1.className = 'fault-row-label';
    label1.textContent = 'Kinematik Tip:';
    const strong1 = document.createElement('strong');
    strong1.textContent = typeDesc;
    row1.appendChild(label1);
    row1.appendChild(strong1);
    popupContent.appendChild(row1);

    const row2 = document.createElement('div');
    row2.className = 'fault-popup-row';
    const label2 = document.createElement('span');
    label2.className = 'fault-row-label';
    label2.textContent = 'Kaynak:';
    const span2 = document.createElement('span');
    span2.className = 'fault-source-mta';
    span2.textContent = 'MTA 1:1.250.000 Diri Fay Veri Seti';
    row2.appendChild(label2);
    row2.appendChild(span2);
    popupContent.appendChild(row2);

    const popup = new Popup({ offset: 10, closeButton: true })
      .setLngLat(lngLat)
      .setDOMContent(popupContent)
      .addTo(mapInstance);

    popup.on('close', () => {
      if (faultPopupRef.current === popup) {
        faultPopupRef.current = null;
      }
    });

    faultPopupRef.current = popup;
  }, []);

  const displayPopup = useCallback((item: EarthquakeItem, mapInstance: Map) => {
    const reducedMotion = prefersReducedMotion();
    mapInstance.flyTo({
      center: [item.longitude, item.latitude],
      zoom: Math.max(mapInstance.getZoom(), 7.5),
      duration: reducedMotion ? 0 : 750,
      essential: false
    });

    clearShareTimer();
    if (faultPopupRef.current) {
      faultPopupRef.current.remove();
      faultPopupRef.current = null;
    }
    if (popupRef.current) {
      popupRef.current.remove();
      popupRef.current = null;
    }

    const magText = formatMagnitudeWithScale(item.magnitude);
    const dateStr = formatTsiWithUtc(item.occurredAt);
    const depthText = formatDepth(item.depthKm);
    const loc = parseItemLocation(item);

    // Build safe DOM tree without innerHTML injection on untrusted data
    const popupContent = document.createElement('div');
    popupContent.className = 'map-popup-card';

    const badge = document.createElement('div');
    badge.className = 'popup-mag-badge tabular-nums';
    badge.textContent = magText;
    popupContent.appendChild(badge);

    const title = document.createElement('div');
    title.className = 'popup-title';
    title.textContent = loc.displayTitle;
    popupContent.appendChild(title);

    if (loc.isOffshore && loc.nearestSettlement) {
      const offshoreRow = document.createElement('div');
      offshoreRow.className = 'popup-row';
      const offshoreSpan = document.createElement('span');
      offshoreSpan.textContent = 'En Yakın TR Kıyısı: ';
      const offshoreStrong = document.createElement('strong');
      offshoreStrong.className = 'tabular-nums';
      offshoreStrong.textContent = `${loc.nearestSettlement} (${loc.distanceKm ?? '-'} km)`;
      offshoreRow.appendChild(offshoreSpan);
      offshoreRow.appendChild(offshoreStrong);
      popupContent.appendChild(offshoreRow);
    }

    const dateRow = document.createElement('div');
    dateRow.className = 'popup-row';
    const dateSpan = document.createElement('span');
    dateSpan.textContent = 'Tarih: ';
    const dateStrong = document.createElement('strong');
    dateStrong.className = 'tabular-nums';
    dateStrong.textContent = dateStr;
    dateRow.appendChild(dateSpan);
    dateRow.appendChild(dateStrong);
    popupContent.appendChild(dateRow);

    const depthRow = document.createElement('div');
    depthRow.className = 'popup-row';
    const depthSpan = document.createElement('span');
    depthSpan.textContent = 'Derinlik: ';
    const depthStrong = document.createElement('strong');
    depthStrong.className = 'tabular-nums';
    depthStrong.textContent = depthText;
    depthRow.appendChild(depthSpan);
    depthRow.appendChild(depthStrong);
    popupContent.appendChild(depthRow);

    const srcRow = document.createElement('div');
    srcRow.className = 'popup-row';
    const srcSpan = document.createElement('span');
    srcSpan.textContent = 'Kaynak: ';
    const srcStrong = document.createElement('strong');
    const sourceLabel = formatSourceFullLabel(item.source);
    const qualityLabel = formatSolutionQuality(item.solutionQuality, false);
    srcStrong.textContent = qualityLabel ? `${sourceLabel} (${qualityLabel})` : sourceLabel;
    srcRow.appendChild(srcSpan);
    srcRow.appendChild(srcStrong);
    popupContent.appendChild(srcRow);

    const actionsDiv = document.createElement('div');
    actionsDiv.className = 'popup-actions';

    const btnShare = document.createElement('button');
    btnShare.className = 'popup-btn-share';
    btnShare.type = 'button';
    btnShare.title = 'Deprem bağlantısını kopyala veya paylaş';
    btnShare.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="18" cy="5" r="3"></circle><circle cx="6" cy="12" r="3"></circle><circle cx="18" cy="19" r="3"></circle><line x1="8.59" y1="13.51" x2="15.42" y2="17.49"></line><line x1="15.41" y1="6.51" x2="8.59" y2="10.49"></line></svg><span>Paylaş</span>';

    const btnDetail = document.createElement('button');
    btnDetail.className = 'popup-btn-detail';
    btnDetail.type = 'button';
    btnDetail.textContent = 'Detaylar →';

    actionsDiv.appendChild(btnShare);
    actionsDiv.appendChild(btnDetail);
    popupContent.appendChild(actionsDiv);

    btnDetail.addEventListener('click', () => {
      onOpenDetailRef.current(item);
    });

    btnShare.addEventListener('click', async () => {
      const shareUrl = `${window.location.origin}/deprem/${encodeURIComponent(item.id)}`;
      const magCompact = formatMagnitudeCompact(item.magnitude);
      const shareTitle = `${magCompact} - ${loc.displayTitle}`;
      const sourceName = formatSourceLabel(item.source);
      const shareText = `${loc.displayTitle} - ${magText} deprem (${dateStr}). ${sourceName} verisiyle inceleyin:`;

      if (typeof navigator !== 'undefined' && navigator.share) {
        try {
          await navigator.share({ title: shareTitle, text: shareText, url: shareUrl });
          return;
        } catch (err: unknown) {
          if (err instanceof Error && err.name === 'AbortError') return;
        }
      }

      try {
        await navigator.clipboard.writeText(shareUrl);
        const originalHtml = btnShare.innerHTML;
        btnShare.innerHTML = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="20 6 9 17 4 12"></polyline></svg><span>Kopyalandı</span>';
        clearShareTimer();
        shareResetTimerRef.current = window.setTimeout(() => {
          btnShare.innerHTML = originalHtml;
          shareResetTimerRef.current = null;
        }, 2000);
      } catch (err) {
        console.warn('Bağlantı kopyalanamadı:', err);
      }
    });

    const popup = new Popup({ offset: 15, closeButton: true })
      .setLngLat([item.longitude, item.latitude])
      .setDOMContent(popupContent)
      .addTo(mapInstance);

    popup.on('close', () => {
      clearShareTimer();
      if (popupRef.current === popup) {
        popupRef.current = null;
      }
    });

    popupRef.current = popup;
  }, [clearShareTimer]);

  // Build GeoJSON collection
  const getGeoJSONCollection = useCallback((): FeatureCollection<Point> => {
    const features: Feature<Point>[] = itemsRef.current.map((item) => {
      const hasMag = item.magnitude?.value !== null && item.magnitude?.value !== undefined && !Number.isNaN(item.magnitude.value);
      const magVal = hasMag ? item.magnitude!.value! : null;
      const magFormatted = hasMag ? item.magnitude!.value!.toFixed(1) : '';

      return {
        type: 'Feature',
        geometry: {
          type: 'Point',
          coordinates: [item.longitude, item.latitude]
        },
        properties: {
          id: item.id,
          magnitude: magVal,
          sortKey: magVal ?? -1,
          magFormatted,
          type: item.magnitude?.type ?? '',
          place: item.place ?? 'Bilinmeyen Konum',
          depthKm: item.depthKm,
          occurredAt: item.occurredAt
        }
      };
    });

    return {
      type: 'FeatureCollection',
      features
    };
  }, []);

  // Enforce Turkish language labels on map vector symbol layers
  const applyTurkishLabels = useCallback((map: Map) => {
    try {
      const style = map.getStyle();
      if (!style || !style.layers) return;

      style.layers.forEach((layer) => {
        if (
          layer.type === 'symbol' &&
          layer.layout &&
          layer.layout['text-field'] &&
          (layer.id.startsWith('place_') || layer.id.startsWith('water_'))
        ) {
          map.setLayoutProperty(layer.id, 'text-field', [
            'coalesce',
            ['get', 'name:tr'],
            ['get', 'name_tr'],
            ['get', 'name'],
            ['get', 'name:latin'],
            ['get', 'name_en']
          ]);
        }
      });
    } catch (err) {
      console.warn('Turkish labels could not be applied:', err);
    }
  }, []);

  // Ensure earthquake layers exist on the map
  const ensureEarthquakeLayers = useCallback((map: Map) => {
    const geojsonData = getGeoJSONCollection();

    if (!map.getSource('earthquakes')) {
      map.addSource('earthquakes', {
        type: 'geojson',
        data: geojsonData
      });
    } else {
      (map.getSource('earthquakes') as GeoJSONSource).setData(geojsonData);
    }

    const magColorExpression: StyleSpecification['layers'][number] extends never ? never : unknown = [
      'case',
      ['==', ['get', 'magnitude'], null],
      '#64748b',
      [
        'step',
        ['get', 'magnitude'],
        '#22c55e', 3.0,
        '#eab308', 4.5,
        '#f97316', 6.0,
        '#ef4444'
      ]
    ];

    if (!map.getLayer('earthquakes-glow')) {
      map.addLayer({
        id: 'earthquakes-glow',
        type: 'circle',
        source: 'earthquakes',
        layout: {
          'circle-sort-key': ['get', 'sortKey']
        },
        paint: {
          'circle-radius': [
            'interpolate', ['linear'], ['coalesce', ['get', 'magnitude'], 1.5],
            1, 10,
            3, 18,
            5, 26,
            7, 38
          ],
          'circle-color': magColorExpression as never,
          'circle-opacity': 0.25,
          'circle-blur': 0.4
        }
      });
    }

    if (!map.getLayer('earthquakes-circle')) {
      map.addLayer({
        id: 'earthquakes-circle',
        type: 'circle',
        source: 'earthquakes',
        layout: {
          'circle-sort-key': ['get', 'sortKey']
        },
        paint: {
          'circle-radius': [
            'interpolate', ['linear'], ['coalesce', ['get', 'magnitude'], 1.5],
            1, 6,
            3, 10,
            5, 16,
            7, 24
          ],
          'circle-color': magColorExpression as never,
          'circle-stroke-width': 1.5,
          'circle-stroke-color': '#090d16'
        }
      });
    }

    if (!map.getLayer('earthquakes-label')) {
      map.addLayer({
        id: 'earthquakes-label',
        type: 'symbol',
        source: 'earthquakes',
        minzoom: 5.0,
        layout: {
          'text-field': ['get', 'magFormatted'],
          'text-font': ['Noto Sans Regular'],
          'text-size': [
            'interpolate', ['linear'], ['zoom'],
            5.0, 9,
            7.0, 10.5,
            9.0, 12
          ],
          'text-anchor': 'center',
          'symbol-sort-key': ['-', ['coalesce', ['get', 'magnitude'], -1]],
          'text-allow-overlap': false,
          'text-ignore-placement': false
        },
        paint: {
          'text-color': '#ffffff',
          'text-halo-color': '#090d16',
          'text-halo-width': 1.5
        }
      });
    }
  }, [getGeoJSONCollection]);

  // Lazy-load and synchronize MTA active fault line layers
  const ensureFaultLayers = useCallback(async (map: Map, visible: boolean) => {
    const hasSource = Boolean(map.getSource('mta-faults'));

    if (!visible && !hasSource) {
      return;
    }

    if (!hasSource) {
      const faultsGeoJson = await loadFaultsGeoJson();
      if (mapRef.current !== map || !styleReadyRef.current) return;
      if (!map.getSource('mta-faults')) {
        map.addSource('mta-faults', {
          type: 'geojson',
          data: faultsGeoJson
        });
      }
    }

    if (mapRef.current !== map || !styleReadyRef.current) return;
    const visibility = showFaultsRef.current ? 'visible' : 'none';
    const beforeId = map.getLayer('earthquakes-glow') ? 'earthquakes-glow' : undefined;

    if (!map.getLayer('mta-faults-casing')) {
      map.addLayer({
        id: 'mta-faults-casing',
        type: 'line',
        source: 'mta-faults',
        layout: {
          visibility,
          'line-cap': 'round',
          'line-join': 'round'
        },
        paint: {
          'line-color': '#090d16',
          'line-width': [
            'interpolate', ['linear'], ['zoom'],
            4, 2.5,
            7, 3.8,
            10, 5.0
          ],
          'line-opacity': 0.85
        }
      }, beforeId);
    } else {
      map.setLayoutProperty('mta-faults-casing', 'visibility', visibility);
    }

    if (!map.getLayer('mta-faults-line')) {
      map.addLayer({
        id: 'mta-faults-line',
        type: 'line',
        source: 'mta-faults',
        layout: {
          visibility,
          'line-cap': 'round',
          'line-join': 'round'
        },
        paint: {
          'line-color': [
            'match', ['get', 'type'],
            'STRIKE_SLIP', '#ef4444',
            'NORMAL', '#f59e0b',
            'THRUST', '#38bdf8',
            '#ef4444'
          ],
          'line-width': [
            'interpolate', ['linear'], ['zoom'],
            4, 1.2,
            7, 2.2,
            10, 3.5
          ],
          'line-opacity': 0.95
        }
      }, beforeId);
    } else {
      map.setLayoutProperty('mta-faults-line', 'visibility', visibility);
    }

    if (!map.getLayer('mta-faults-label')) {
      map.addLayer({
        id: 'mta-faults-label',
        type: 'symbol',
        source: 'mta-faults',
        minzoom: 7.2,
        layout: {
          visibility,
          'text-field': ['get', 'name'],
          'text-font': ['Noto Sans Regular'],
          'text-size': [
            'interpolate', ['linear'], ['zoom'],
            7.2, 9,
            10, 11
          ],
          'symbol-placement': 'line',
          'text-anchor': 'center',
          'text-max-angle': 30,
          'text-offset': [0, 0.6]
        },
        paint: {
          'text-color': '#cbd5e1',
          'text-halo-color': '#090d16',
          'text-halo-width': 2.0
        }
      }, beforeId);
    } else {
      map.setLayoutProperty('mta-faults-label', 'visibility', visibility);
    }

    if (!map.getLayer('mta-faults-hitbox')) {
      map.addLayer({
        id: 'mta-faults-hitbox',
        type: 'line',
        source: 'mta-faults',
        layout: {
          visibility
        },
        paint: {
          'line-width': 18,
          'line-opacity': 0.0
        }
      }, beforeId);
    } else {
      map.setLayoutProperty('mta-faults-hitbox', 'visibility', visibility);
    }
  }, []);

  // Initialize Map
  useEffect(() => {
    if (!mapContainerRef.current) return;

    let disposed = false;
    const isCompactViewport = typeof window !== 'undefined' && window.innerWidth <= 900;
    let map: Map;
    try {
      map = new Map({
        container: mapContainerRef.current,
        style: turkishDarkStyle,
        center: DEFAULT_MAP_CENTER, // Turkey center
        zoom: DEFAULT_MAP_ZOOM,
        attributionControl: false,
        maxBounds: [
          [20.0, 32.0], // Southwest boundary
          [50.0, 45.0]  // Northeast boundary
        ]
      });

      map.addControl(new NavigationControl({ showCompass: true }), 'top-right');
      map.addControl(new ScaleControl({ unit: 'metric' }), 'bottom-left');
      map.addControl(new AttributionControl({
        compact: isCompactViewport,
        customAttribution: '© <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a> | <a href="https://openfreemap.org" target="_blank" rel="noopener">OpenFreeMap</a> | MTA Diri Faylar'
      }), 'bottom-right');
    } catch (err: unknown) {
      console.error('[EarthquakeMap] Harita başlatılamadı:', err);
      void Promise.resolve().then(() => {
        if (!disposed) {
          setMapError('Harita tarayıcınızda başlatılamadı (WebGL desteği kapalı veya kullanılamıyor olabilir). Deprem listesini ve detayları harita olmadan kullanmaya devam edebilirsiniz.');
        }
      });
      return () => {
        disposed = true;
      };
    }

    mapRef.current = map;
    styleReadyRef.current = false;

    const collapseCompactAttribution = () => {
      if (!isCompactViewport || !mapContainerRef.current) return;
      const attribEl = mapContainerRef.current.querySelector<HTMLElement>('.maplibregl-ctrl-attrib.maplibregl-compact');
      if (attribEl) {
        attribEl.removeAttribute('open');
        attribEl.classList.remove('maplibregl-compact-show');
      }
    };
    collapseCompactAttribution();

    const handleLoaded = () => {
      if (mapRef.current !== map) return;
      styleReadyRef.current = true;
      setMapError(null);
      collapseCompactAttribution();
      applyTurkishLabels(map);
      ensureEarthquakeLayers(map);
      if (showFaultsRef.current) {
        void ensureFaultLayers(map, true);
      }
      if (selectedItemRef.current) {
        displayPopup(selectedItemRef.current, map);
      }
    };

    map.once('load', handleLoaded);

    const interactiveLayers = ['earthquakes-circle', 'earthquakes-label'];

    // Dynamic click handler for earthquake markers and fault lines
    map.on('click', (e) => {
      const activeLayers = interactiveLayers.filter((l) => map.getLayer(l));
      if (activeLayers.length > 0) {
        const features = map.queryRenderedFeatures(e.point, { layers: activeLayers });
        if (features && features.length > 0) {
          const props = features[0].properties as { id?: string } | undefined;
          const item = props?.id ? itemsRef.current.find((it) => it.id === props.id) : undefined;
          if (item) {
            onSelectRef.current(item);
            return;
          }
        }
      }

      // Check fault lines if faults layer is active
      if (showFaultsRef.current && map.getLayer('mta-faults-hitbox')) {
        const faultFeatures = map.queryRenderedFeatures(e.point, { layers: ['mta-faults-hitbox'] });
        if (faultFeatures && faultFeatures.length > 0) {
          displayFaultPopup(faultFeatures[0].properties as FaultFeatureProps, [e.lngLat.lng, e.lngLat.lat], map);
        }
      }
    });

    // Layer-scoped hover cursor (avoids unthrottled queryRenderedFeatures on every mousemove)
    const setPointer = () => {
      map.getCanvas().style.cursor = 'pointer';
    };
    const clearPointer = () => {
      map.getCanvas().style.cursor = '';
    };
    map.on('mouseenter', 'earthquakes-circle', setPointer);
    map.on('mouseleave', 'earthquakes-circle', clearPointer);
    map.on('mouseenter', 'earthquakes-label', setPointer);
    map.on('mouseleave', 'earthquakes-label', clearPointer);
    map.on('mouseenter', 'mta-faults-hitbox', setPointer);
    map.on('mouseleave', 'mta-faults-hitbox', clearPointer);

    return () => {
      disposed = true;
      clearShareTimer();
      popupRef.current?.remove();
      popupRef.current = null;
      faultPopupRef.current?.remove();
      faultPopupRef.current = null;
      styleReadyRef.current = false;
      mapRef.current = null;
      map.remove();
    };
  }, [applyTurkishLabels, clearShareTimer, ensureEarthquakeLayers, ensureFaultLayers, displayPopup, displayFaultPopup]);

  // Update GeoJSON data when items change
  useEffect(() => {
    const map = mapRef.current;
    if (!map || !styleReadyRef.current) return;

    itemsRef.current = items;
    const source = map.getSource('earthquakes') as GeoJSONSource | undefined;
    if (source) {
      source.setData(getGeoJSONCollection());
    } else {
      ensureEarthquakeLayers(map);
    }
  }, [items, ensureEarthquakeLayers, getGeoJSONCollection]);

  // Synchronize fault layer visibility when showFaults changes
  useEffect(() => {
    const map = mapRef.current;
    if (!map || !styleReadyRef.current) return;
    if (!showFaults && faultPopupRef.current) {
      faultPopupRef.current.remove();
      faultPopupRef.current = null;
    }
    void ensureFaultLayers(map, showFaults);
  }, [showFaults, ensureFaultLayers]);

  // Center & popup on selected earthquake
  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;
    if (!selectedItem) {
      clearShareTimer();
      popupRef.current?.remove();
      popupRef.current = null;
      return;
    }
    if (!styleReadyRef.current) return;
    displayPopup(selectedItem, map);
  }, [selectedItem, displayPopup, clearShareTimer]);

  // Center on active province when selected
  useEffect(() => {
    const map = mapRef.current;
    if (!map || !activeProvince) return;
    if (selectedItemRef.current) return;

    map.flyTo({
      center: [activeProvince.lng, activeProvince.lat],
      zoom: activeProvince.zoom,
      duration: prefersReducedMotion() ? 0 : 900,
      essential: false
    });
  }, [activeProvince]);

  // Resize map when visibility changes
  useEffect(() => {
    if (!isVisible) return;
    const rafId = window.requestAnimationFrame(() => {
      mapRef.current?.resize();
    });
    return () => window.cancelAnimationFrame(rafId);
  }, [isVisible]);

  const handleResetMapView = useCallback(() => {
    const map = mapRef.current;
    if (!map) return;

    if (popupRef.current) {
      popupRef.current.remove();
      popupRef.current = null;
    }
    if (faultPopupRef.current) {
      faultPopupRef.current.remove();
      faultPopupRef.current = null;
    }

    const cameraOptions = {
      center: DEFAULT_MAP_CENTER,
      zoom: DEFAULT_MAP_ZOOM,
      bearing: 0,
      pitch: 0
    };

    if (prefersReducedMotion()) {
      map.jumpTo(cameraOptions);
    } else {
      map.flyTo({ ...cameraOptions, duration: 700, essential: true });
    }
  }, []);

  return (
    <div className="map-wrapper" aria-label="Deprem Haritası">
      <div ref={mapContainerRef} className="map-container" />

      {mapError && (
        <div className="map-error-fallback" role="alert">
          <div className="error-boundary-card">
            <span className="error-boundary-icon" aria-hidden="true">
              <IconAlertTriangle size={28} />
            </span>
            <h2 className="error-boundary-title">Harita başlatılamadı</h2>
            <p className="error-boundary-message">{mapError}</p>
            <button
              type="button"
              className="btn-error-retry"
              onClick={onRetryMap}
            >
              Haritayı Yeniden Dene
            </button>
          </div>
        </div>
      )}

      {!mapError && (
        <>
          <button
            type="button"
            className="btn-map-reset"
            onClick={handleResetMapView}
            title="Haritayı sıfırla"
            aria-label="Harita görünümünü sıfırla"
          >
            <IconResetView size={15} />
          </button>

          {/* MTA Faults Toggle & Legend */}
          <div className="map-fault-controls">
            <button
              type="button"
              className={`btn-toggle-faults ${showFaults ? 'active' : ''}`}
              onClick={toggleFaults}
              title="MTA Diri Fay Hatları Katmanını Aç/Kapat"
              aria-pressed={showFaults}
            >
              <svg className="fault-icon-svg" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                <polygon points="13 2 3 14 12 14 11 22 21 10 12 10 13 2" />
              </svg>
              <span>Diri Faylar</span>
              <span className={`fault-status-tag ${showFaults ? 'on' : 'off'}`}>
                {showFaults ? 'Açık' : 'Kapalı'}
              </span>
            </button>

            {showFaults && (
              <div className="faults-mini-legend">
                <span className="legend-item"><span className="fault-legend-line line-red" /> Doğrultu Atımlı (KAF/DAF)</span>
                <span className="legend-item"><span className="fault-legend-line line-amber" /> Normal / Graben</span>
                <span className="legend-item"><span className="fault-legend-line line-blue" /> Bindirme / Ters</span>
              </div>
            )}
          </div>

          {/* Map Legend */}
          <div className="map-legend">
            <span className="legend-title">Büyüklük:</span>
            <span className="legend-item"><span className="legend-dot dot-green" /> &lt; 3.0</span>
            <span className="legend-item"><span className="legend-dot dot-yellow" /> 3.0–4.4</span>
            <span className="legend-item"><span className="legend-dot dot-orange" /> 4.5–5.9</span>
            <span className="legend-item"><span className="legend-dot dot-red" /> &ge; 6.0</span>
          </div>
        </>
      )}
    </div>
  );
};

export const EarthquakeMap: React.FC<EarthquakeMapProps> = (props) => {
  const [retryKey, setRetryKey] = useState<number>(0);
  const handleRetryMap = useCallback(() => {
    setRetryKey((prev) => prev + 1);
  }, []);

  return <EarthquakeMapCanvas key={retryKey} {...props} onRetryMap={handleRetryMap} />;
};
