const assert = require("node:assert/strict");
const test = require("node:test");
const { Readable } = require("node:stream");
const { createPushService, decrypt } = require("../push-service.cjs");

function response(status, body = null) {
  return {
    status,
    ok: status >= 200 && status < 300,
    async json() { return body; },
    async text() { return ""; }
  };
}

function request(body) {
  const req = Readable.from([Buffer.from(JSON.stringify(body))]);
  req.method = "POST";
  req.headers = { authorization: "Bearer valid-user-session" };
  req.socket = { remoteAddress: "127.0.0.1" };
  return req;
}

function output() {
  return {
    status: 0,
    body: "",
    writeHead(status) { this.status = status; },
    end(body) { this.body = body || ""; }
  };
}

test("FCM registration stores only an encrypted token and hash", async () => {
  const key = Buffer.alloc(32, 9);
  let stored;
  const service = createPushService({
    env: {
      NEXCHAT_PUSH_SERVICE_ROLE_KEY: "server-only",
      NEXCHAT_PUSH_ENCRYPTION_KEY: key.toString("base64"),
      SUPABASE_ANON_KEY: "public-anon"
    },
    fetchImpl: async (url, init = {}) => {
      if (String(url).endsWith("/auth/v1/user")) return response(200, { id: "11111111-1111-4111-8111-111111111111" });
      stored = JSON.parse(init.body);
      return response(204);
    },
    webPush: { setVapidDetails() {} },
    logger: { error() {}, warn() {} }
  });
  const token = "fcm-registration-token-".repeat(8);
  const res = output();
  await service.handle(request({ token }), res, "/push/fcm/register");
  assert.equal(res.status, 200);
  assert.equal(JSON.parse(res.body).ok, true);
  assert.equal(stored.platform, "android");
  assert.equal(stored.token_hash.length, 64);
  assert.notEqual(stored.token_ciphertext, token);
  assert.equal(decrypt(stored.token_ciphertext, key), token);
});

test("FCM registration rejects malformed tokens before storage", async () => {
  let databaseTouched = false;
  const service = createPushService({
    env: {
      NEXCHAT_PUSH_SERVICE_ROLE_KEY: "server-only",
      NEXCHAT_PUSH_ENCRYPTION_KEY: Buffer.alloc(32, 2).toString("base64"),
      SUPABASE_ANON_KEY: "public-anon"
    },
    fetchImpl: async (url) => {
      if (String(url).endsWith("/auth/v1/user")) return response(200, { id: "11111111-1111-4111-8111-111111111111" });
      databaseTouched = true;
      return response(204);
    },
    webPush: { setVapidDetails() {} },
    logger: { error() {}, warn() {} }
  });
  const res = output();
  await service.handle(request({ token: "short" }), res, "/push/fcm/register");
  assert.equal(res.status, 400);
  assert.equal(databaseTouched, false);
});


test("Web FCM registration stores the web platform", async () => {
  const key = Buffer.alloc(32, 7);
  let stored;
  const service = createPushService({
    env: {
      NEXCHAT_PUSH_SERVICE_ROLE_KEY: "server-only",
      NEXCHAT_PUSH_ENCRYPTION_KEY: key.toString("base64"),
      SUPABASE_ANON_KEY: "public-anon"
    },
    fetchImpl: async (url, init = {}) => {
      if (String(url).endsWith("/auth/v1/user")) return response(200, { id: "11111111-1111-4111-8111-111111111111" });
      stored = JSON.parse(init.body);
      return response(204);
    },
    webPush: { setVapidDetails() {} },
    logger: { error() {}, warn() {} }
  });
  const res = output();
  await service.handle(request({ token: "web-fcm-registration-token-".repeat(8), platform: "web" }), res, "/push/fcm/register");
  assert.equal(res.status, 200);
  assert.equal(stored.platform, "web");
});
