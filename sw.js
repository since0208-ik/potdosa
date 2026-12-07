// 분양수첩 오프라인 캐시: 앱 파일은 먼저 캐시에서, 없으면 네트워크
const V = 'sucheop-v2';
const FILES = ['./', './index.html', './manifest.webmanifest', './img/hi.webp', './img/fight.webp', './img/jump.webp', './img/moved.webp', './img/panic.webp', './img/focus.webp', './img/face.webp', './img/icon-192.png', './img/icon-512.png', './fonts/allimjang-R.woff2', './fonts/allimjang-B.woff2'];
self.addEventListener('install', (e) => { e.waitUntil(caches.open(V).then((c) => c.addAll(FILES)).then(() => self.skipWaiting())); });
self.addEventListener('activate', (e) => { e.waitUntil(caches.keys().then((ks) => Promise.all(ks.filter((k) => k !== V).map((k) => caches.delete(k)))).then(() => self.clients.claim())); });
self.addEventListener('fetch', (e) => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin === location.origin && (req.mode === 'navigate' || url.pathname.endsWith('index.html'))) {
    // 화면은 새 버전을 먼저 받아 오고, 안 되면 캐시
    e.respondWith(fetch(req).then((r) => { const cp = r.clone(); caches.open(V).then((c) => c.put('./index.html', cp)); return r; }).catch(() => caches.match('./index.html')));
    return;
  }
  e.respondWith(caches.match(req).then((hit) => hit || fetch(req).then((r) => { if (r.ok && (url.origin === location.origin || /jsdelivr|fonts\.(googleapis|gstatic)/.test(url.host))) { const cp = r.clone(); caches.open(V).then((c) => c.put(req, cp)); } return r; })));
});
