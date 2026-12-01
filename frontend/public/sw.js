// Service Worker for Türkiye Deprem İzleme Haritası
// Scope: Static application shell precaching only. No tile caching. No API data hoarding.

const CACHE_NAME = 'deprem-shell-v4';
const MAX_ASSET_CACHE_ENTRIES = 30;

const STATIC_PRECACHE = [
  '/index.html',
  '/manifest.webmanifest',
  '/favicon.svg',
  '/icons/icon.svg',
  '/icons/icon-192.png',
  '/icons/icon-512.png',
  '/icons/icon-maskable.png',
  '/icons/apple-touch-icon.png'
];

const STATIC_PRECACHE_SET = new Set(STATIC_PRECACHE);

function isCacheFirstShellPath(pathname) {
  return (
    STATIC_PRECACHE_SET.has(pathname) ||
    pathname.startsWith('/assets/') ||
    pathname.startsWith('/icons/')
  );
}

async function pruneAssetCache(cache) {
  const keys = await cache.keys();
  const assetKeys = keys.filter((req) => {
    try {
      return new URL(req.url).pathname.startsWith('/assets/');
    } catch {
      return false;
    }
  });
  if (assetKeys.length <= MAX_ASSET_CACHE_ENTRIES) return;
  const excess = assetKeys.length - MAX_ASSET_CACHE_ENTRIES;
  await Promise.all(assetKeys.slice(0, excess).map((req) => cache.delete(req)));
}

// Install: Pre-cache core application shell
self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME).then((cache) => {
      return cache.addAll(STATIC_PRECACHE);
    }).then(() => self.skipWaiting())
  );
});

// Activate: Cleanup old caches & claim clients immediately
self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) => {
      return Promise.all(
        keys.map((key) => {
          if (key !== CACHE_NAME) {
            return caches.delete(key);
          }
          return undefined;
        })
      );
    }).then(() => self.clients.claim())
  );
});

// Fetch strategy
self.addEventListener('fetch', (event) => {
  const { request } = event;

  // Ignore non-GET requests
  if (request.method !== 'GET') return;

  const url = new URL(request.url);

  // 1. External origins (map vector tiles, CDNs): bypass service worker completely
  if (url.origin !== self.location.origin) {
    return;
  }

  // 2. API Calls (/api/...) and Archive endpoints (/archive/...):
  // Never serve cache-first from Service Worker so API errors surface honestly
  // and mutable archive manifests (/archive/manifest.json) always revalidate.
  if (url.pathname.startsWith('/api/') || url.pathname.startsWith('/archive/')) {
    return;
  }

  // 3. Navigation requests: Network-First with validated root HTML Cache Update, falling back to cached /index.html
  if (request.mode === 'navigate') {
    const isRootShellPath = url.pathname === '/' || url.pathname === '/index.html';
    event.respondWith(
      fetch(request)
        .then((response) => {
          const contentType = response.headers.get('content-type') || '';
          if (
            isRootShellPath &&
            response &&
            response.status === 200 &&
            response.type === 'basic' &&
            contentType.includes('text/html')
          ) {
            const clone = response.clone();
            event.waitUntil(
              caches.open(CACHE_NAME).then((cache) => cache.put('/index.html', clone))
            );
          }
          return response;
        })
        .catch(async () => {
          const cachedIndex = await caches.match('/index.html');
          return cachedIndex || Response.error();
        })
    );
    return;
  }

  // 4. Restrict Cache-First strictly to the precached app shell and versioned static assets.
  // Non-shell same-origin resources (e.g. sitemap.xml, robots.txt, archive files) bypass SW cache.
  if (!isCacheFirstShellPath(url.pathname)) {
    return;
  }

  event.respondWith(
    caches.match(request).then(async (cachedResponse) => {
      if (cachedResponse) {
        return cachedResponse;
      }
      try {
        const networkResponse = await fetch(request);
        if (networkResponse && networkResponse.status === 200 && networkResponse.type === 'basic') {
          const clone = networkResponse.clone();
          event.waitUntil(
            caches.open(CACHE_NAME).then(async (cache) => {
              await cache.put(request, clone);
              if (url.pathname.startsWith('/assets/')) {
                await pruneAssetCache(cache);
              }
            })
          );
        }
        return networkResponse;
      } catch {
        // Return a proper offline Response instead of null
        return new Response('Network offline and asset not cached', {
          status: 503,
          statusText: 'Service Unavailable',
          headers: { 'Content-Type': 'text/plain' }
        });
      }
    })
  );
});
