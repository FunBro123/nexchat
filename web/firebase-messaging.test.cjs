const assert = require("node:assert/strict");
const fs = require("node:fs");
const test = require("node:test");

const web = fs.readFileSync("web/index.html", "utf8");
const docs = fs.readFileSync("docs/index.html", "utf8");
const worker = fs.readFileSync("web/fcm/firebase-messaging-sw.js", "utf8");

test("Web and docs clients stay byte-for-byte synchronized", () => {
  assert.equal(docs, web);
});

test("Firebase Web Messaging is initialized with the registered NEXCHAT web app", () => {
  assert.ok(web.includes("firebase-messaging-compat.js"));
  assert.ok(web.includes("projectId:\"nexchat-4cc38\""));
  assert.ok(web.includes("function getNexFirebaseMessaging()"));
  assert.ok(web.includes("FIREBASE_WEB_VAPID_KEY"));
});

test("Web FCM tokens are registered and revoked through authenticated API", () => {
  assert.ok(web.includes("pushApi('/push/fcm/register',{token,platform:'web'})"));
  assert.ok(web.includes("pushApi('/push/fcm/unregister',{token})"));
  assert.ok(web.includes("session?.access_token"));
});

test("Firebase service worker handles background notifications and click-through", () => {
  assert.ok(worker.includes("firebase.messaging()"));
  assert.ok(worker.includes("onBackgroundMessage"));
  assert.ok(worker.includes("notificationclick"));
});
