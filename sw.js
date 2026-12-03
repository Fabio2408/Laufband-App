// Immer zuerst aus dem Netz laden, damit Updates sofort ankommen.
// Die Kopie im Speicher dient nur dem Start ohne Internet (Bluetooth braucht keins).
const CACHE = 'hg6';

self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', event => event.waitUntil(self.clients.claim()));

self.addEventListener('fetch', event => {
  const request = event.request;
  if (request.method !== 'GET' || new URL(request.url).origin !== self.location.origin) return;
  // Geteilte Links hängen Parameter an: alle Aufrufe der Seite teilen sich einen Eintrag
  const key = request.mode === 'navigate' ? new URL('./', self.location).href : request.url.split('?')[0];
  event.respondWith((async () => {
    try {
      const response = await fetch(request);
      if (response.ok) {
        const cache = await caches.open(CACHE);
        await cache.put(key, response.clone());
      }
      return response;
    } catch (error) {
      const cached = await caches.match(key);
      if (cached) return cached;
      throw error;
    }
  })());
});
