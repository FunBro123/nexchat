self.addEventListener('push', event => {
  let payload = {};
  try { payload = event.data ? event.data.json() : {}; } catch {}
  if (payload.type !== 'sync') return;
  event.waitUntil(self.registration.showNotification('NEXCHAT', {
    body: 'У вас новое сообщение',
    tag: 'nexchat-' + String(payload.chatId || 'messages'),
    data: { chatId: payload.chatId || null },
    icon: './icon-192.png',
    badge: './icon-192.png'
  }));
});

self.addEventListener('notificationclick', event => {
  event.notification.close();
  event.waitUntil((async () => {
    const windows = await clients.matchAll({ type: 'window', includeUncontrolled: true });
    for (const client of windows) {
      if ('focus' in client) {
        await client.focus();
        return;
      }
    }
    await clients.openWindow('./');
  })());
});
