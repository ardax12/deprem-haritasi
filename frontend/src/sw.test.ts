import { describe, expect, it, vi } from 'vitest';
import swSource from '../public/sw.js?raw';

interface MockFetchEvent {
  request: {
    method: string;
    url: string;
    mode: string;
  };
  respondWith: ReturnType<typeof vi.fn>;
  waitUntil: ReturnType<typeof vi.fn>;
}

function createBasicResponse(body: string, contentType: string): Response {
  const response = new Response(body, {
    status: 200,
    headers: { 'content-type': contentType }
  });
  Object.defineProperty(response, 'type', { value: 'basic' });
  return response;
}

function loadServiceWorker() {
  const listeners = new Map<string, (event: unknown) => void>();
  const cacheStore = new Map<string, Response>();

  const mockCache = {
    addAll: vi.fn().mockResolvedValue(undefined),
    keys: vi.fn().mockResolvedValue([]),
    put: vi.fn().mockImplementation(async (req: string | { url: string }, res: Response) => {
      const key = typeof req === 'string' ? req : req.url;
      cacheStore.set(key, res);
    }),
    delete: vi.fn().mockResolvedValue(true)
  };

  const mockCaches = {
    open: vi.fn().mockResolvedValue(mockCache),
    keys: vi.fn().mockResolvedValue([]),
    delete: vi.fn().mockResolvedValue(true),
    match: vi.fn().mockImplementation(async (req: string | { url: string }) => {
      const key = typeof req === 'string' ? req : req.url;
      return cacheStore.get(key);
    })
  };

  const mockFetch = vi.fn().mockImplementation(async (req: { mode?: string }) => {
    if (req?.mode === 'navigate') {
      return createBasicResponse('<!doctype html><html></html>', 'text/html; charset=utf-8');
    }
    return createBasicResponse('ok', 'application/javascript');
  });

  const mockSelf = {
    location: { origin: 'https://depremharitasi.net' },
    skipWaiting: vi.fn().mockResolvedValue(undefined),
    clients: { claim: vi.fn().mockResolvedValue(undefined) },
    addEventListener: vi.fn((type: string, handler: (event: unknown) => void) => {
      listeners.set(type, handler);
    })
  };

  const runner = new Function('self', 'caches', 'fetch', 'Response', 'URL', swSource) as (
    swSelf: typeof mockSelf,
    swCaches: typeof mockCaches,
    swFetch: typeof mockFetch,
    swResponse: typeof Response,
    swUrl: typeof URL
  ) => void;

  runner(mockSelf, mockCaches, mockFetch, Response, URL);

  const dispatchFetch = (url: string, mode: string = 'cors', method: string = 'GET'): MockFetchEvent => {
    const fetchHandler = listeners.get('fetch');
    if (!fetchHandler) {
      throw new Error('Service worker did not register a fetch listener');
    }
    const event: MockFetchEvent = {
      request: { method, url, mode },
      respondWith: vi.fn(),
      waitUntil: vi.fn()
    };
    fetchHandler(event);
    return event;
  };

  return { dispatchFetch, mockCache, mockCaches, mockFetch };
}

describe('Service Worker fetch routing', () => {
  it('bypasses /archive/manifest.json, archive shards, /api/, and non-shell routes so updates revalidate', () => {
    const { dispatchFetch } = loadServiceWorker();

    for (const bypassedUrl of [
      'https://depremharitasi.net/archive/manifest.json',
      'https://depremharitasi.net/archive/2026-04-deadbeef.json',
      'https://depremharitasi.net/api/v1/earthquakes',
      'https://depremharitasi.net/sitemap.xml',
      'https://depremharitasi.net/robots.txt'
    ]) {
      const event = dispatchFetch(bypassedUrl);
      expect(event.respondWith, `Expected ${bypassedUrl} to bypass SW cache`).not.toHaveBeenCalled();
    }
  });

  it('keeps cache-first handling for precached shell entries and wraps asset writes in event.waitUntil', async () => {
    const { dispatchFetch, mockCache } = loadServiceWorker();

    for (const cachedUrl of [
      'https://depremharitasi.net/assets/index-abc123.js',
      'https://depremharitasi.net/icons/icon-192.png',
      'https://depremharitasi.net/manifest.webmanifest',
      'https://depremharitasi.net/favicon.svg'
    ]) {
      const event = dispatchFetch(cachedUrl);
      expect(event.respondWith, `Expected ${cachedUrl} to use SW cache-first`).toHaveBeenCalledTimes(1);
      const responsePromise = event.respondWith.mock.calls[0]?.[0] as Promise<Response>;
      const response = await responsePromise;
      expect(response.status).toBe(200);
      expect(event.waitUntil, `Expected ${cachedUrl} cache write to use event.waitUntil`).toHaveBeenCalledTimes(1);
      await (event.waitUntil.mock.calls[0]?.[0] as Promise<unknown>);
    }

    expect(mockCache.put).toHaveBeenCalledTimes(4);
  });

  it('only updates cached /index.html for root navigations and never overwrites it with route-specific HTML', async () => {
    const { dispatchFetch, mockCache } = loadServiceWorker();

    for (const routeUrl of [
      'https://depremharitasi.net/son-depremler/istanbul',
      'https://depremharitasi.net/deprem/afad:731199'
    ]) {
      const event = dispatchFetch(routeUrl, 'navigate');
      expect(event.respondWith).toHaveBeenCalledTimes(1);
      const response = await (event.respondWith.mock.calls[0]?.[0] as Promise<Response>);
      expect(response.status).toBe(200);
      expect(event.waitUntil).not.toHaveBeenCalled();
    }
    expect(mockCache.put).not.toHaveBeenCalled();

    for (const rootUrl of [
      'https://depremharitasi.net/',
      'https://depremharitasi.net/index.html'
    ]) {
      const event = dispatchFetch(rootUrl, 'navigate');
      expect(event.respondWith).toHaveBeenCalledTimes(1);
      const response = await (event.respondWith.mock.calls[0]?.[0] as Promise<Response>);
      expect(response.status).toBe(200);
      expect(event.waitUntil).toHaveBeenCalledTimes(1);
      await (event.waitUntil.mock.calls[0]?.[0] as Promise<unknown>);
    }
    expect(mockCache.put).toHaveBeenCalledTimes(2);
    expect(mockCache.put).toHaveBeenCalledWith('/index.html', expect.any(Response));
  });
});
