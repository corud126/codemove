/* 웹 푸시 서비스 워커 — 앱을 닫아 두어도 알림을 띄우고, 누르면 해당 화면을 연다. 화면 캐시는 하지 않음 */
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (e) => e.waitUntil(self.clients.claim()));

self.addEventListener('push', (e) => {
  let data = {};
  try { data = e.data ? e.data.json() : {}; } catch (_) { /* 내용이 없으면 기본 문구 */ }
  e.waitUntil(self.registration.showNotification(data.title || '명품익스프레스', {
    body: data.body || '새 알림이 도착했어요.',
    icon: '/images/app/icon-192.png',
    badge: '/images/app/badge-96.png',
    lang: 'ko',
    data: { url: data.url || '/notifications' },
  }));
});

self.addEventListener('notificationclick', (e) => {
  e.notification.close();
  // 우리 사이트 안의 주소만 연다
  const target = new URL(e.notification.data.url, self.location.origin);
  const url = target.origin === self.location.origin ? target.href : self.location.origin;
  e.waitUntil(self.clients.openWindow(url));
});
