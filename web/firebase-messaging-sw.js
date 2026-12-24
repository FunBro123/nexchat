importScripts('https://www.gstatic.com/firebasejs/10.14.1/firebase-app-compat.js');
importScripts('https://www.gstatic.com/firebasejs/10.14.1/firebase-messaging-compat.js');

firebase.initializeApp({
  apiKey: 'AIzaSyDosx2G4E3-RkkQW0TvifQWv9ivm7dGbX4',
  authDomain: 'nexchat-4cc38.firebaseapp.com',
  projectId: 'nexchat-4cc38',
  storageBucket: 'nexchat-4cc38.firebasestorage.app',
  messagingSenderId: '24081498756',
  appId: '1:24081498756:web:26db2ad94144d1862f38d1',
  measurementId: 'G-P040XBVSWR'
});

const messaging = firebase.messaging();
messaging.onBackgroundMessage(payload => {
  // FCM notification payloads are displayed automatically by the browser.
  // Keep message content out of push payloads; NEXCHAT syncs chat data after opening.
  if (!payload?.notification) {
    self.registration.showNotification('NEXCHAT', {
      body: 'У вас новое сообщение',
      tag: 'nexchat-message',
      data: { url: './' }
    });
  }
});

self.addEventListener('notificationclick', event => {
  event.notification.close();
  event.waitUntil((async () => {
    const windows = await clients.matchAll({ type: 'window', includeUncontrolled: true });
    for (const client of windows) {
      if ('focus' in client) {
        await client.focus();
        if ('navigate' in client) await client.navigate('./');
        return;
      }
    }
    await clients.openWindow('./');
  })());
});
