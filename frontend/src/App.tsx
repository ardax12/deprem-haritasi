import { useState, useEffect, useCallback, useMemo, useRef, lazy, Suspense } from 'react';
import { Header } from './components/Header';
import { FilterBar, type LocationStatus } from './components/FilterBar';
import { EarthquakeList } from './components/EarthquakeList';
import { IconMap, IconList, IconWifiOff, IconAlertTriangle } from './components/Icons';
import { AiSummarySnippet } from './components/AiSummarySnippet';
import { ErrorBoundary } from './components/ErrorBoundary';
import { findProvinceBySlug, findProvinceByName, type ProvinceData } from './data/provinces';
import { useSeo } from './hooks/useSeo';
import type { Coordinates } from './utils/geoHelper';
import {
  filterByMagnitudeTier,
  groupMatchedEarthquakes,
  type DisplayEarthquakeItem,
  type EventViewMode,
  type MagnitudeTierFilter
} from './utils/eventGrouping';
import type { EarthquakeItem, FilterParams, Freshness, PageInfo, EarthquakeDetail } from './types/earthquake';
import { fetchEarthquakes, fetchEarthquakeDetail, computeTimeWindow, type TimeWindow } from './services/api';
import './App.css';

const EarthquakeMap = lazy(() =>
  import('./components/EarthquakeMap').then((m) => ({ default: m.EarthquakeMap }))
);
const EarthquakeDetailModal = lazy(() =>
  import('./components/EarthquakeDetailModal').then((m) => ({ default: m.EarthquakeDetailModal }))
);
const InfoModal = lazy(() =>
  import('./components/InfoModal').then((m) => ({ default: m.InfoModal }))
);

interface BeforeInstallPromptEvent extends Event {
  prompt: () => Promise<void>;
  userChoice: Promise<{ outcome: 'accepted' | 'dismissed' }>;
}

const defaultFilters: FilterParams = {
  timeRange: '24h',
  minMagnitude: null,
  place: '',
  sortBy: 'occurredAt:desc'
};

const VISIBILITY_REFRESH_COOLDOWN_MS = 30_000;
const VALID_TIME_RANGES = new Set<FilterParams['timeRange']>(['24h', '3d', '7d', '30d']);
const VALID_SOURCES = new Set<NonNullable<FilterParams['source']>>(['ALL', 'AFAD', 'KOERI']);
const VALID_TIERS = new Set<Exclude<MagnitudeTierFilter, null>>(['green', 'yellow', 'orange', 'red']);

const getInitialProvince = (): ProvinceData | null => {
  if (typeof window === 'undefined') return null;
  const path = window.location.pathname;
  const match = path.match(/^\/son-depremler\/([a-z0-9-]+)\/?$/i);
  if (match) {
    return findProvinceBySlug(match[1]) || null;
  }
  return null;
};

const getInitialEventId = (): string | null => {
  if (typeof window === 'undefined') return null;
  const pathMatch = window.location.pathname.match(/^\/deprem\/([^/]+)\/?$/i);
  if (pathMatch) {
    try {
      return decodeURIComponent(pathMatch[1]);
    } catch {
      return pathMatch[1];
    }
  }
  const params = new URLSearchParams(window.location.search);
  return params.get('event');
};

const parseInitialFilters = (initProv: ProvinceData | null): FilterParams => {
  if (typeof window === 'undefined') {
    return initProv ? { ...defaultFilters, place: initProv.name } : defaultFilters;
  }
  const params = new URLSearchParams(window.location.search);
  const rawRange = params.get('range') as FilterParams['timeRange'] | null;
  const timeRange: FilterParams['timeRange'] = rawRange && VALID_TIME_RANGES.has(rawRange) ? rawRange : '24h';

  const rawMinMag = params.get('minMag');
  let minMagnitude: number | null = null;
  if (rawMinMag !== null && rawMinMag.trim() !== '') {
    const parsed = Number.parseFloat(rawMinMag);
    if (!Number.isNaN(parsed) && parsed >= 0 && parsed <= 10) {
      minMagnitude = parsed;
    }
  }

  const rawSource = params.get('source')?.toUpperCase() as FilterParams['source'] | undefined;
  const source: FilterParams['source'] = rawSource && VALID_SOURCES.has(rawSource) && rawSource !== 'ALL'
    ? rawSource
    : undefined;

  const rawSort = params.get('sort');
  const sortBy: FilterParams['sortBy'] = rawSort === 'magnitude:desc' ? 'magnitude:desc' : 'occurredAt:desc';

  const rawPlace = params.get('q')?.trim() || '';
  const place = initProv ? initProv.name : rawPlace;

  return {
    timeRange,
    minMagnitude,
    ...(source ? { source } : {}),
    place,
    sortBy
  };
};

const getInitialViewMode = (): EventViewMode => {
  if (typeof window === 'undefined') return 'unified';
  return new URLSearchParams(window.location.search).get('view') === 'all' ? 'all' : 'unified';
};

const getInitialTier = (): MagnitudeTierFilter => {
  if (typeof window === 'undefined') return null;
  const rawTier = new URLSearchParams(window.location.search).get('tier') as Exclude<MagnitudeTierFilter, null> | null;
  return rawTier && VALID_TIERS.has(rawTier) ? rawTier : null;
};

const getFilterCacheKey = (f: FilterParams): string =>
  JSON.stringify({
    t: f.timeRange,
    m: f.minMagnitude ?? null,
    p: (f.place ?? '').trim().toLowerCase(),
    s: f.source || 'ALL',
    o: f.sortBy
  });

const SNAPSHOT_STORAGE_KEY = 'deprem_last_snapshot';
const FALLBACK_SNAPSHOT_ITEM_LIMIT = 50;

interface OfflineSnapshot {
  filterKey: string;
  items: EarthquakeItem[];
  page: PageInfo;
  freshness: Freshness;
  timeWindow?: TimeWindow;
  truncated?: boolean;
  timestamp: number;
}

const isValidTimeWindow = (value: unknown): value is TimeWindow => {
  if (!value || typeof value !== 'object') return false;
  const candidate = value as { start?: unknown; end?: unknown };
  return typeof candidate.start === 'string' && typeof candidate.end === 'string';
};

const persistOfflineSnapshot = (
  filterKey: string,
  items: EarthquakeItem[],
  page: PageInfo,
  freshness: Freshness,
  timeWindow: TimeWindow
): void => {
  const fullSnapshot: OfflineSnapshot = {
    filterKey,
    items,
    page,
    freshness,
    timeWindow,
    truncated: false,
    timestamp: Date.now()
  };

  try {
    localStorage.setItem(SNAPSHOT_STORAGE_KEY, JSON.stringify(fullSnapshot));
  } catch {
    // Fallback to a compact snapshot if storage quota is exceeded; mark as truncated
    // so pagination reloads page 0 before requesting page 1.
    try {
      const fallbackItems = items.slice(0, FALLBACK_SNAPSHOT_ITEM_LIMIT);
      const compactSnapshot: OfflineSnapshot = {
        ...fullSnapshot,
        items: fallbackItems,
        truncated: items.length > fallbackItems.length
      };
      localStorage.setItem(SNAPSHOT_STORAGE_KEY, JSON.stringify(compactSnapshot));
    } catch {
      // Ignore storage quota / privacy mode errors
    }
  }
};

export function App() {
  const [activeProvince, setActiveProvince] = useState<ProvinceData | null>(getInitialProvince);
  const [filters, setFilters] = useState<FilterParams>(() => parseInitialFilters(getInitialProvince()));
  const [viewMode, setViewMode] = useState<EventViewMode>(getInitialViewMode);
  const [activeTier, setActiveTier] = useState<MagnitudeTierFilter>(getInitialTier);
  const [items, setItems] = useState<EarthquakeItem[]>([]);
  const [pageInfo, setPageInfo] = useState<PageInfo | null>(null);
  const [freshness, setFreshness] = useState<Freshness | undefined>(undefined);
  const [selectedItem, setSelectedItem] = useState<EarthquakeItem | null>(null);
  const [modalItem, setModalItem] = useState<EarthquakeItem | null>(null);
  const [infoModalOpen, setInfoModalOpen] = useState<boolean>(false);
  const [loading, setLoading] = useState<boolean>(true);
  const [loadingMore, setLoadingMore] = useState<boolean>(false);
  const [needsPageZeroReload, setNeedsPageZeroReload] = useState<boolean>(false);
  const [error, setError] = useState<string | null>(null);
  const [deepLinkNotice, setDeepLinkNotice] = useState<string | null>(null);
  const [activeTab, setActiveTab] = useState<'map' | 'list'>('map');
  const [isMobileViewport, setIsMobileViewport] = useState<boolean>(() =>
    typeof window !== 'undefined' && typeof window.matchMedia === 'function'
      ? window.matchMedia('(max-width: 900px)').matches
      : typeof window !== 'undefined' && window.innerWidth <= 900
  );
  const [isOnline, setIsOnline] = useState<boolean>(typeof navigator !== 'undefined' ? navigator.onLine : true);
  const [installPrompt, setInstallPrompt] = useState<BeforeInstallPromptEvent | null>(null);
  const [nowMs, setNowMs] = useState<number>(() => Date.now());
  const [userLocation, setUserLocation] = useState<Coordinates | null>(null);
  const [locationStatus, setLocationStatus] = useState<LocationStatus>('idle');

  const abortControllerRef = useRef<AbortController | null>(null);
  const loadMoreAbortRef = useRef<AbortController | null>(null);
  const deepLinkAbortRef = useRef<AbortController | null>(null);
  const activeRequestIdRef = useRef<number>(0);
  const deepLinkedItemRef = useRef<EarthquakeItem | null>(null);
  const currentTimeWindowRef = useRef<TimeWindow>(computeTimeWindow(defaultFilters.timeRange));
  const displayedFilterKeyRef = useRef<string | null>(null);
  const needsPageZeroReloadRef = useRef<boolean>(false);
  const itemsRef = useRef<EarthquakeItem[]>(items);
  const isOnlineRef = useRef<boolean>(isOnline);
  const lastRefreshAtRef = useRef<number>(0);
  const placeInputRef = useRef<HTMLInputElement | null>(null);
  const mapTabRef = useRef<HTMLButtonElement | null>(null);
  const listTabRef = useRef<HTMLButtonElement | null>(null);
  const listPanelRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return;
    const mq = window.matchMedia('(max-width: 900px)');
    const handleChange = (e: MediaQueryListEvent) => setIsMobileViewport(e.matches);
    mq.addEventListener('change', handleChange);
    return () => mq.removeEventListener('change', handleChange);
  }, []);

  useEffect(() => {
    itemsRef.current = items;
  }, [items]);

  useEffect(() => {
    isOnlineRef.current = isOnline;
  }, [isOnline]);

  // Synchronized 30-second client clock for honest staleness badges and relative timestamps
  useEffect(() => {
    const timer = window.setInterval(() => {
      setNowMs(Date.now());
    }, 30_000);
    return () => window.clearInterval(timer);
  }, []);

  // Power-user keyboard shortcut: '/' focuses the region search input when no modal/input is active
  useEffect(() => {
    const handleGlobalKeyDown = (e: KeyboardEvent) => {
      if (e.key !== '/' || e.ctrlKey || e.metaKey || e.altKey) return;
      if (modalItem || infoModalOpen) return;
      const target = e.target as HTMLElement | null;
      if (
        target &&
        (target.tagName === 'INPUT' ||
          target.tagName === 'TEXTAREA' ||
          target.tagName === 'SELECT' ||
          target.isContentEditable)
      ) {
        return;
      }
      if (placeInputRef.current) {
        e.preventDefault();
        placeInputRef.current.focus();
      }
    };
    window.addEventListener('keydown', handleGlobalKeyDown);
    return () => window.removeEventListener('keydown', handleGlobalKeyDown);
  }, [modalItem, infoModalOpen]);

  // Monitor network online/offline status
  useEffect(() => {
    const handleOnline = () => setIsOnline(true);
    const handleOffline = () => setIsOnline(false);

    window.addEventListener('online', handleOnline);
    window.addEventListener('offline', handleOffline);

    return () => {
      window.removeEventListener('online', handleOnline);
      window.removeEventListener('offline', handleOffline);
    };
  }, []);

  // Monitor PWA install prompt
  useEffect(() => {
    const handleBeforeInstall = (e: Event) => {
      e.preventDefault();
      setInstallPrompt(e as BeforeInstallPromptEvent);
    };

    const handleAppInstalled = () => {
      setInstallPrompt(null);
    };

    window.addEventListener('beforeinstallprompt', handleBeforeInstall);
    window.addEventListener('appinstalled', handleAppInstalled);

    return () => {
      window.removeEventListener('beforeinstallprompt', handleBeforeInstall);
      window.removeEventListener('appinstalled', handleAppInstalled);
    };
  }, []);

  const handleInstallApp = useCallback(async () => {
    if (!installPrompt) return;
    await installPrompt.prompt();
    try {
      const choice = await installPrompt.userChoice;
      if (choice && choice.outcome === 'accepted') {
        setInstallPrompt(null);
      }
    } catch (err) {
      console.warn('Uygulama yükleme isteği tamamlanamadı:', err);
    }
  }, [installPrompt]);

  const loadDeepLinkedEvent = useCallback((eventId: string) => {
    deepLinkAbortRef.current?.abort();
    const controller = new AbortController();
    deepLinkAbortRef.current = controller;

    fetchEarthquakeDetail(eventId, controller.signal)
      .then((res: EarthquakeDetail) => {
        if (controller.signal.aborted) return;
        deepLinkedItemRef.current = res.current;
        setDeepLinkNotice(null);
        setItems((prev) => (prev.some((it) => it.id === res.current.id) ? prev : [res.current, ...prev]));
        setSelectedItem(res.current);
        setModalItem(res.current);
      })
      .catch((err: unknown) => {
        if (err instanceof Error && err.name === 'AbortError') return;
        setDeepLinkNotice('Paylaşılan deprem kaydı bulunamadı veya arşiv süresi dolmuş olabilir.');
      });
  }, []);

  // Deep-link initial check: supports both /deprem/:id and ?event=<id>
  useEffect(() => {
    const eventId = getInitialEventId();
    if (!eventId) return;
    loadDeepLinkedEvent(eventId);
    return () => {
      deepLinkAbortRef.current?.abort();
    };
  }, [loadDeepLinkedEvent]);

  // Listen to browser Back/Forward (popstate)
  useEffect(() => {
    const handlePopState = () => {
      const prov = getInitialProvince();
      setActiveProvince(prov);
      const path = window.location.pathname;
      if (prov) {
        setFilters((prev) => (prev.place === prov.name ? prev : { ...prev, place: prov.name }));
      } else if (path === '/' || path === '/son-depremler' || path === '/son-depremler/') {
        setFilters((prev) => (prev.place === '' ? prev : { ...prev, place: '' }));
      }

      const eventId = getInitialEventId();
      if (!eventId) {
        deepLinkAbortRef.current?.abort();
        deepLinkedItemRef.current = null;
        setModalItem(null);
        setDeepLinkNotice(null);
      } else {
        const found = itemsRef.current.find((it) => it.id === eventId);
        if (found) {
          setSelectedItem(found);
          setModalItem(found);
          setDeepLinkNotice(null);
        } else {
          setDeepLinkNotice(null);
          loadDeepLinkedEvent(eventId);
        }
      }
    };

    window.addEventListener('popstate', handlePopState);
    return () => window.removeEventListener('popstate', handlePopState);
  }, [loadDeepLinkedEvent]);

  const [prevFilters, setPrevFilters] = useState(filters);
  if (filters !== prevFilters) {
    const prevFilterKey = getFilterCacheKey(prevFilters);
    const nextFilterKey = getFilterCacheKey(filters);
    setPrevFilters(filters);
    setLoading(true);
    setLoadingMore(false);
    setError(null);
    if (nextFilterKey !== prevFilterKey) {
      setItems([]);
      setPageInfo(null);
      setSelectedItem(null);
      setNeedsPageZeroReload(false);
    }
  }

  const executeFetch = useCallback((activeFilters: FilterParams) => {
    let ignore = false;
    abortControllerRef.current?.abort();
    loadMoreAbortRef.current?.abort();

    const controller = new AbortController();
    abortControllerRef.current = controller;
    const requestId = ++activeRequestIdRef.current;

    const pinnedWindow = computeTimeWindow(activeFilters.timeRange);
    const filterKey = getFilterCacheKey(activeFilters);
    lastRefreshAtRef.current = Date.now();

    fetchEarthquakes(activeFilters, 0, undefined, controller.signal)
      .then((response) => {
        if (ignore || requestId !== activeRequestIdRef.current) return;
        const loadedItems = [...response.items];
        if (deepLinkedItemRef.current && !loadedItems.some((it) => it.id === deepLinkedItemRef.current!.id)) {
          loadedItems.unshift(deepLinkedItemRef.current);
        }
        currentTimeWindowRef.current = pinnedWindow;
        displayedFilterKeyRef.current = filterKey;
        needsPageZeroReloadRef.current = false;
        setNeedsPageZeroReload(false);
        setItems(loadedItems);
        setPageInfo(response.page);
        setFreshness(response.freshness);
        setError(null);

        persistOfflineSnapshot(filterKey, response.items, response.page, response.freshness, pinnedWindow);
      })
      .catch((err: unknown) => {
        if (ignore || (err instanceof Error && err.name === 'AbortError')) return;
        if (requestId === activeRequestIdRef.current) {
          const message = err instanceof Error ? err.message : 'Veriler alınamadı';
          setError(message);

          // Retain existing rows on failure only when they already belong to this exact filter
          if (displayedFilterKeyRef.current === filterKey && itemsRef.current.length > 0) {
            return;
          }

          let restoredFromSnapshot = false;
          try {
            const cached = localStorage.getItem(SNAPSHOT_STORAGE_KEY);
            if (cached) {
              const parsed = JSON.parse(cached) as Partial<OfflineSnapshot>;
              if (parsed.filterKey === filterKey && Array.isArray(parsed.items) && parsed.items.length > 0) {
                const expectedFirstPageCount = parsed.page
                  ? Math.min(parsed.page.size, parsed.page.totalElements)
                  : parsed.items.length;
                const restoredTimeWindow = isValidTimeWindow(parsed.timeWindow)
                  ? parsed.timeWindow
                  : null;
                const isIncompleteSnapshot =
                  Boolean(parsed.truncated) ||
                  parsed.items.length < expectedFirstPageCount ||
                  !restoredTimeWindow;

                displayedFilterKeyRef.current = filterKey;
                needsPageZeroReloadRef.current = isIncompleteSnapshot;
                setNeedsPageZeroReload(isIncompleteSnapshot);
                if (restoredTimeWindow && !isIncompleteSnapshot) {
                  currentTimeWindowRef.current = restoredTimeWindow;
                }
                setItems(parsed.items);
                setPageInfo(parsed.page ?? null);
                if (parsed.freshness) {
                  setFreshness({ ...parsed.freshness, status: 'stale' });
                }
                restoredFromSnapshot = true;
              }
            }
          } catch {
            // Ignore corrupted cache
          }

          if (!restoredFromSnapshot) {
            displayedFilterKeyRef.current = null;
            needsPageZeroReloadRef.current = false;
            setNeedsPageZeroReload(false);
            setItems([]);
            setPageInfo(null);
            setSelectedItem(null);
          }
        }
      })
      .finally(() => {
        if (!ignore && requestId === activeRequestIdRef.current) {
          setLoading(false);
        }
      });

    return () => {
      ignore = true;
      controller.abort();
    };
  }, []);

  const refreshData = useCallback(() => {
    setLoading(true);
    setLoadingMore(false);
    setError(null);
    executeFetch(filters);
  }, [executeFetch, filters]);

  // Fetch first page whenever filters change
  useEffect(() => executeFetch(filters), [executeFetch, filters]);

  // Periodic 2-minute auto-refresh (only when tab is visible and online, with cooldown)
  useEffect(() => {
    const interval = setInterval(() => {
      if (document.visibilityState === 'visible' && isOnlineRef.current) {
        refreshData();
      }
    }, 2 * 60 * 1000);

    const handleVisibilityChange = () => {
      if (
        document.visibilityState === 'visible' &&
        isOnlineRef.current &&
        Date.now() - lastRefreshAtRef.current >= VISIBILITY_REFRESH_COOLDOWN_MS
      ) {
        refreshData();
      }
    };

    document.addEventListener('visibilitychange', handleVisibilityChange);

    return () => {
      clearInterval(interval);
      document.removeEventListener('visibilitychange', handleVisibilityChange);
    };
  }, [refreshData]);

  // Cancel any in-flight requests on unmount
  useEffect(() => {
    return () => {
      abortControllerRef.current?.abort();
      loadMoreAbortRef.current?.abort();
    };
  }, []);

  const handleLoadMore = useCallback(async () => {
    const activeFilterKey = getFilterCacheKey(filters);
    if (!pageInfo || loadingMore || displayedFilterKeyRef.current !== activeFilterKey) return;

    const shouldReloadPageZero = needsPageZeroReloadRef.current;
    const targetPage = shouldReloadPageZero ? 0 : pageInfo.currentPage + 1;
    if (!shouldReloadPageZero && targetPage >= pageInfo.totalPages) return;

    loadMoreAbortRef.current?.abort();
    const controller = new AbortController();
    loadMoreAbortRef.current = controller;

    setLoadingMore(true);
    const requestId = activeRequestIdRef.current;
    const pinnedWindow = shouldReloadPageZero
      ? computeTimeWindow(filters.timeRange)
      : currentTimeWindowRef.current;
    const requestTimeWindow = shouldReloadPageZero ? undefined : pinnedWindow;

    try {
      const response = await fetchEarthquakes(filters, targetPage, requestTimeWindow, controller.signal);
      if (requestId === activeRequestIdRef.current && !controller.signal.aborted) {
        if (shouldReloadPageZero) {
          const loadedItems = [...response.items];
          if (deepLinkedItemRef.current && !loadedItems.some((it) => it.id === deepLinkedItemRef.current!.id)) {
            loadedItems.unshift(deepLinkedItemRef.current);
          }
          currentTimeWindowRef.current = pinnedWindow;
          displayedFilterKeyRef.current = activeFilterKey;
          needsPageZeroReloadRef.current = false;
          setNeedsPageZeroReload(false);
          setItems(loadedItems);
          persistOfflineSnapshot(activeFilterKey, response.items, response.page, response.freshness, pinnedWindow);
        } else {
          setItems((prev) => {
            const existingIds = new Set(prev.map((it) => it.id));
            const freshItems = response.items.filter((it) => !existingIds.has(it.id));
            return [...prev, ...freshItems];
          });
        }
        setPageInfo(response.page);
        setFreshness(response.freshness);
        setError(null);
      }
    } catch (err: unknown) {
      if (err instanceof Error && err.name === 'AbortError') return;
      if (requestId === activeRequestIdRef.current) {
        const message = err instanceof Error ? err.message : 'Daha fazla kayıt yüklenemedi';
        setError(message);
      }
    } finally {
      if (requestId === activeRequestIdRef.current) {
        setLoadingMore(false);
      }
    }
  }, [filters, loadingMore, pageInfo]);

  const handleFilterChange = useCallback((updated: Partial<FilterParams>) => {
    deepLinkedItemRef.current = null;
    if (updated.place !== undefined) {
      const trimmed = updated.place.trim();
      setSelectedItem(null);
      if (trimmed === '') {
        setActiveProvince(null);
        if (typeof window !== 'undefined' && window.location.pathname.startsWith('/son-depremler')) {
          window.history.pushState({}, '', '/');
        }
      } else {
        const matched = findProvinceByName(trimmed);
        setActiveProvince(matched || null);
        if (typeof window !== 'undefined') {
          if (matched) {
            const newPath = `/son-depremler/${matched.slug}`;
            if (window.location.pathname !== newPath) {
              window.history.pushState({}, '', newPath);
            }
          } else if (window.location.pathname.startsWith('/son-depremler')) {
            window.history.pushState({}, '', '/');
          }
        }
      }
    }
    if (updated.minMagnitude !== undefined) {
      setActiveTier(null);
    }
    setFilters((prev) => ({ ...prev, ...updated }));
  }, []);

  const handleFilterReset = useCallback(() => {
    deepLinkedItemRef.current = null;
    setSelectedItem(null);
    setFilters(defaultFilters);
    setActiveTier(null);
    setActiveProvince(null);
    if (typeof window !== 'undefined' && window.location.pathname.startsWith('/son-depremler')) {
      window.history.pushState({}, '', '/');
    }
  }, []);

  const handleSelectProvinceSlug = useCallback((slug: string) => {
    const matched = findProvinceBySlug(slug);
    if (!matched) return;
    handleFilterChange({ place: matched.name });
  }, [handleFilterChange]);

  // Sync non-default filters, view mode, and tier selection to URL query params for bookmarking/sharing
  useEffect(() => {
    if (typeof window === 'undefined') return;
    const url = new URL(window.location.href);
    if (url.pathname.startsWith('/deprem/')) return;

    if (filters.timeRange !== '24h') {
      url.searchParams.set('range', filters.timeRange);
    } else {
      url.searchParams.delete('range');
    }

    if (filters.minMagnitude !== null && filters.minMagnitude !== undefined) {
      url.searchParams.set('minMag', filters.minMagnitude.toFixed(1));
    } else {
      url.searchParams.delete('minMag');
    }

    if (filters.source && filters.source !== 'ALL') {
      url.searchParams.set('source', filters.source);
    } else {
      url.searchParams.delete('source');
    }

    const trimmedPlace = filters.place.trim();
    if (trimmedPlace && !activeProvince) {
      url.searchParams.set('q', trimmedPlace);
    } else {
      url.searchParams.delete('q');
    }

    if (filters.sortBy !== 'occurredAt:desc') {
      url.searchParams.set('sort', filters.sortBy);
    } else {
      url.searchParams.delete('sort');
    }

    if (activeTier) {
      url.searchParams.set('tier', activeTier);
    } else {
      url.searchParams.delete('tier');
    }

    if (viewMode === 'all') {
      url.searchParams.set('view', 'all');
    } else {
      url.searchParams.delete('view');
    }

    const nextHref = `${url.pathname}${url.search}${url.hash}`;
    const currentHref = `${window.location.pathname}${window.location.search}${window.location.hash}`;
    if (nextHref !== currentHref) {
      window.history.replaceState(window.history.state, '', nextHref);
    }
  }, [filters, activeProvince, activeTier, viewMode]);

  const handleSelectItem = useCallback((item: EarthquakeItem) => {
    setSelectedItem(item);
    if (typeof window !== 'undefined' && window.innerWidth <= 900) {
      setActiveTab('map');
    }
  }, []);

  const handleKeyboardSelectItem = useCallback((item: EarthquakeItem) => {
    setSelectedItem(item);
  }, []);

  const handleOpenDetail = useCallback((item: EarthquakeItem) => {
    setSelectedItem(item);
    setModalItem(item);
    setDeepLinkNotice(null);
    const url = new URL(window.location.href);
    if (url.searchParams.get('event') !== item.id && !url.pathname.startsWith('/deprem/')) {
      url.searchParams.set('event', item.id);
      window.history.pushState({ modal: true, eventId: item.id }, '', url.toString());
    }
  }, []);

  const handleCloseModal = useCallback(() => {
    deepLinkedItemRef.current = null;
    setModalItem(null);

    if (typeof window === 'undefined') return;
    const state = window.history.state as { modal?: boolean } | null;
    if (state?.modal) {
      window.history.back();
      return;
    }

    const url = new URL(window.location.href);
    if (url.pathname.startsWith('/deprem/')) {
      window.history.replaceState({}, '', '/');
    } else if (url.searchParams.has('event')) {
      url.searchParams.delete('event');
      window.history.replaceState({}, '', url.toString());
    }
  }, []);

  const handleOpenInfo = useCallback(() => setInfoModalOpen(true), []);
  const handleCloseInfo = useCallback(() => setInfoModalOpen(false), []);

  // Opt-in, browser-only distance calculation: never auto-prompted and never sent to any server
  const handleToggleLocation = useCallback(() => {
    if (userLocation) {
      setUserLocation(null);
      setLocationStatus('idle');
      return;
    }
    if (typeof navigator === 'undefined' || !navigator.geolocation) {
      setLocationStatus('unsupported');
      return;
    }
    setLocationStatus('loading');
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        setUserLocation({ lat: pos.coords.latitude, lng: pos.coords.longitude });
        setLocationStatus('active');
      },
      () => {
        setUserLocation(null);
        setLocationStatus('denied');
      },
      { enableHighAccuracy: false, timeout: 10_000, maximumAge: 300_000 }
    );
  }, [userLocation]);

  const handleMobileTabKeyDown = useCallback((e: React.KeyboardEvent<HTMLButtonElement>) => {
    if (e.key === 'ArrowRight' || e.key === 'ArrowLeft') {
      e.preventDefault();
      const next = activeTab === 'map' ? 'list' : 'map';
      setActiveTab(next);
      (next === 'map' ? mapTabRef : listTabRef).current?.focus();
    } else if (e.key === 'Home') {
      e.preventDefault();
      setActiveTab('map');
      mapTabRef.current?.focus();
    } else if (e.key === 'End') {
      e.preventDefault();
      setActiveTab('list');
      listTabRef.current?.focus();
    }
  }, [activeTab]);

  const handleSkipToList = useCallback((e: React.MouseEvent<HTMLAnchorElement>) => {
    e.preventDefault();
    setActiveTab('list');
    window.requestAnimationFrame(() => {
      listPanelRef.current?.focus();
    });
  }, []);

  const rawTotalCount = pageInfo ? pageInfo.totalElements : items.length;
  const hasMore = pageInfo
    ? needsPageZeroReload || pageInfo.currentPage + 1 < pageInfo.totalPages
    : false;
  const isAllSources = !filters.source || filters.source === 'ALL';
  const isUnifiedActive = isAllSources && viewMode === 'unified';

  const groupedEntries = useMemo<DisplayEarthquakeItem[]>(
    () => (isUnifiedActive ? groupMatchedEarthquakes(items) : items.map((primary) => ({ primary }))),
    [isUnifiedActive, items]
  );

  const summaryItems = useMemo(
    () => groupedEntries.map((entry) => entry.primary),
    [groupedEntries]
  );

  const visibleEntries = useMemo(
    () => filterByMagnitudeTier(groupedEntries, activeTier),
    [groupedEntries, activeTier]
  );

  const visibleItems = useMemo(
    () => visibleEntries.map((entry) => entry.primary),
    [visibleEntries]
  );

  const mergedCount = items.length - groupedEntries.length;
  const displayTotalCount = activeTier
    ? visibleEntries.length
    : isUnifiedActive
      ? groupedEntries.length
      : rawTotalCount;
  const countTitle = isUnifiedActive && mergedCount > 0
    ? `${groupedEntries.length} birleştirilmiş olay (${items.length} AFAD/Kandilli kaynak raporu)`
    : 'Listelenen deprem kaydı sayısı';
  const mobileTabCountText = displayTotalCount > visibleEntries.length
    ? `${visibleEntries.length}/${displayTotalCount}`
    : `${visibleEntries.length}`;

  useSeo({
    provinceName: activeProvince?.name,
    activeItem: modalItem
  });

  return (
    <div className="app-container">
      <a
        href="#panel-list"
        className="skip-link"
        onClick={handleSkipToList}
      >
        Deprem listesine atla
      </a>

      <Header
        freshness={freshness}
        itemsCount={visibleEntries.length}
        totalCount={displayTotalCount}
        countTitle={countTitle}
        loading={loading}
        onRefresh={refreshData}
        onOpenInfo={handleOpenInfo}
        isOnline={isOnline}
        isInstallable={!!installPrompt}
        onInstall={handleInstallApp}
        nowMs={nowMs}
        activeProvinceName={activeProvince?.name}
        onNavigateHome={handleFilterReset}
      />

      {!isOnline && (
        <div className="global-offline-banner" role="status">
          <span className="offline-icon"><IconWifiOff size={16} /></span>
          <span><strong>Çevrimdışı Mod:</strong> İnternet bağlantısı kesildi. Cihazınızda önbelleğe alınmış son deprem verileri gösterilmektedir.</span>
        </div>
      )}

      <FilterBar
        filters={filters}
        onChange={handleFilterChange}
        onReset={handleFilterReset}
        itemsCount={visibleEntries.length}
        totalCount={displayTotalCount}
        placeInputRef={placeInputRef}
        locationStatus={locationStatus}
        onToggleLocation={handleToggleLocation}
      />

      {deepLinkNotice && (
        <div className="global-error-banner" role="status">
          <span className="error-icon"><IconAlertTriangle size={16} /></span>
          <span>{deepLinkNotice}</span>
          <button type="button" className="btn-error-retry" onClick={() => setDeepLinkNotice(null)}>Kapat</button>
        </div>
      )}

      {error && (
        <div className="global-error-banner" role="alert">
          <span className="error-icon"><IconAlertTriangle size={16} /></span>
          <span><strong>Bağlantı Sorunu:</strong> {error}. Lütfen internet bağlantınızı kontrol edip tekrar deneyin.</span>
          <button type="button" className="btn-error-retry" onClick={refreshData}>Tekrar Dene</button>
        </div>
      )}

      {/* Mobile Tab Switcher */}
      <div className="mobile-tabs" role="tablist" aria-label="Görünüm Seçenekleri">
        <button
          ref={mapTabRef}
          type="button"
          id="tab-map"
          role="tab"
          tabIndex={activeTab === 'map' ? 0 : -1}
          aria-selected={activeTab === 'map'}
          aria-controls="panel-map"
          className={`tab-btn ${activeTab === 'map' ? 'active' : ''}`}
          onClick={() => setActiveTab('map')}
          onKeyDown={handleMobileTabKeyDown}
        >
          <IconMap size={16} />
          <span>Harita</span>
        </button>
        <button
          ref={listTabRef}
          type="button"
          id="tab-list"
          role="tab"
          tabIndex={activeTab === 'list' ? 0 : -1}
          aria-selected={activeTab === 'list'}
          aria-controls="panel-list"
          className={`tab-btn ${activeTab === 'list' ? 'active' : ''}`}
          onClick={() => setActiveTab('list')}
          onKeyDown={handleMobileTabKeyDown}
        >
          <IconList size={16} />
          <span>Olay Listesi <span className="tabular-nums">({mobileTabCountText})</span></span>
        </button>
      </div>

      <main className="main-content">
        <div
          id="panel-map"
          role={isMobileViewport ? 'tabpanel' : undefined}
          aria-labelledby={isMobileViewport ? 'tab-map' : undefined}
          className={`map-panel ${activeTab === 'map' ? 'active-mobile' : ''}`}
        >
          {selectedItem && (
            <button
              type="button"
              className="mobile-back-to-list-btn"
              onClick={() => setActiveTab('list')}
              aria-label="Olay Listesine Dön"
            >
              <IconList size={14} /> Listeye Dön
            </button>
          )}
          <ErrorBoundary
            fallbackTitle="Harita yüklenemedi"
            fallbackMessage="Harita bileşeni başlatılırken bir hata oluştu. Deprem listesini ve detayları harita olmadan kullanmaya devam edebilirsiniz."
            retryLabel="Haritayı Yeniden Dene"
          >
            <Suspense fallback={
              <div className="map-loading-placeholder">
                <div className="loader-spinner" />
                <p>Harita bileşeni yükleniyor...</p>
              </div>
            }>
              <EarthquakeMap
                items={visibleItems}
                selectedItem={selectedItem}
                activeProvince={activeProvince}
                isVisible={activeTab === 'map'}
                onSelect={handleSelectItem}
                onOpenDetail={handleOpenDetail}
              />
            </Suspense>
          </ErrorBoundary>
        </div>

        <div
          ref={listPanelRef}
          id="panel-list"
          role={isMobileViewport ? 'tabpanel' : undefined}
          aria-labelledby={isMobileViewport ? 'tab-list' : undefined}
          tabIndex={-1}
          className={`list-panel ${activeTab === 'list' ? 'active-mobile' : ''}`}
        >
          {activeProvince && (
            <AiSummarySnippet
              items={summaryItems}
              totalCount={displayTotalCount}
              provinceName={activeProvince.name}
              timeRange={filters.timeRange}
              minMagnitude={filters.minMagnitude}
            />
          )}
          <EarthquakeList
            items={visibleItems}
            displayItems={visibleEntries}
            summaryItems={summaryItems}
            selectedItem={selectedItem}
            onSelect={handleSelectItem}
            onKeyboardSelect={handleKeyboardSelectItem}
            onOpenDetail={handleOpenDetail}
            loading={loading}
            timeRange={filters.timeRange}
            totalCount={displayTotalCount}
            countTitle={countTitle}
            hasMore={hasMore}
            loadingMore={loadingMore}
            onLoadMore={handleLoadMore}
            error={error}
            onRetry={refreshData}
            userLocation={userLocation}
            nowMs={nowMs}
            viewMode={viewMode}
            onViewModeChange={setViewMode}
            showViewModeToggle={isAllSources}
            activeTier={activeTier}
            onSelectTier={setActiveTier}
            activeProvinceSlug={activeProvince?.slug}
            onSelectProvinceSlug={handleSelectProvinceSlug}
          />
        </div>
      </main>

      {modalItem && (
        <ErrorBoundary
          key={modalItem.id}
          fallbackTitle="Deprem detayı görüntülenemedi"
          fallbackMessage="Detay penceresi yüklenirken beklenmeyen bir hata oluştu."
          retryLabel="Pencereyi Kapat"
          onReset={handleCloseModal}
        >
          <Suspense fallback={null}>
            <EarthquakeDetailModal
              item={modalItem}
              onClose={handleCloseModal}
              userLocation={userLocation}
              nowMs={nowMs}
            />
          </Suspense>
        </ErrorBoundary>
      )}

      {infoModalOpen && (
        <ErrorBoundary
          key="info-modal"
          fallbackTitle="Bilgi rehberi görüntülenemedi"
          fallbackMessage="Bilgi penceresi açılırken beklenmeyen bir hata oluştu."
          retryLabel="Pencereyi Kapat"
          onReset={handleCloseInfo}
        >
          <Suspense fallback={null}>
            <InfoModal
              isOpen={infoModalOpen}
              onClose={handleCloseInfo}
            />
          </Suspense>
        </ErrorBoundary>
      )}
    </div>
  );
}

export default App;
