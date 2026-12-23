const assert = require("node:assert/strict");
const fs = require("node:fs");
const test = require("node:test");

const web = fs.readFileSync("web/index.html", "utf8");
const docs = fs.readFileSync("docs/index.html", "utf8");
const api = fs.readFileSync("layero/nexchat-api/push-service.cjs", "utf8");
const worker = fs.readFileSync("web/push-service-worker.js", "utf8");

test("Web and docs clients stay byte-for-byte synchronized", () => {
  assert.equal(docs, web);
});

test("Web Push is opt-in and uses the signed-in access token", () => {
  assert.ok(web.includes('id="push-enable"'));
  assert.ok(web.includes("Notification.requestPermission()"));
  assert.ok(web.includes("navigator.serviceWorker.register('./push-service-worker.js'"));
  assert.ok(web.includes("session.access_token"));
  assert.ok(web.includes("platform:'web'"));
});

test("message types request push delivery with mention-only targeting when needed", () => {
  assert.ok(web.includes("notifyPushMessage(sentMessage?.id,mentionIds.length>0)"));
  assert.ok(web.includes("notifyPushMessage(forwardedMessage?.id)"));
  assert.ok(web.includes("async function notifyPushMessage(messageId, mentionOnly = false)"));
  assert.ok(web.includes("mentionOnly"));
});

test("push payload contains only sync identifiers, not message content", () => {
  assert.ok(api.includes('JSON.stringify({ type: "sync", chatId: message.chat_id, messageId: message.id })'));
  assert.ok(!api.includes("message.body"));
});

test("service worker displays a generic notification and handles click", () => {
  assert.ok(worker.includes("showNotification('NEXCHAT'"));
  assert.ok(worker.includes("notificationclick"));
});
