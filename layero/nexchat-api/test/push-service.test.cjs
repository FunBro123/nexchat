const assert = require("node:assert/strict");
const test = require("node:test");
const { createPushService, encrypt, decrypt, isPrivateAddress, validateEndpoint } = require("../push-service.cjs");

test("push credential encryption authenticates ciphertext", () => {
  const key = Buffer.alloc(32, 7);
  const sealed = encrypt("https://push.example.test/secret", key);
  assert.equal(decrypt(sealed, key), "https://push.example.test/secret");
  assert.throws(() => decrypt(sealed, Buffer.alloc(32, 8)));
});

test("private and local IP destinations are rejected", () => {
  for (const address of ["127.0.0.1", "10.0.0.1", "172.16.0.1", "192.168.1.1", "169.254.1.1", "::1", "fc00::1"]) {
    assert.equal(isPrivateAddress(address), true, address);
  }
  assert.equal(isPrivateAddress("1.1.1.1"), false);
});

test("push endpoint validation requires public HTTPS destinations", async () => {
  assert.equal(await validateEndpoint("http://1.1.1.1/push/token"), false);
  assert.equal(await validateEndpoint("https://127.0.0.1/push/token"), false);
  assert.equal(await validateEndpoint("https://1.1.1.1/push/token"), true);
  assert.equal(await validateEndpoint("not a url"), false);
});

test("push config does not expose a key when server secrets are incomplete", async () => {
  const service = createPushService({
    env: { NEXCHAT_PUSH_VAPID_PUBLIC_KEY: "public-only" },
    fetchImpl: async () => { throw new Error("unexpected network request"); },
    webPush: { setVapidDetails() {} }
  });
  assert.equal(service.configured, false);
});

test("push config exposes only the VAPID public key when fully configured", async () => {
  const service = createPushService({
    env: {
      NEXCHAT_PUSH_VAPID_PUBLIC_KEY: "public",
      NEXCHAT_PUSH_VAPID_PRIVATE_KEY: "private",
      NEXCHAT_PUSH_VAPID_SUBJECT: "mailto:test@example.test",
      NEXCHAT_PUSH_SERVICE_ROLE_KEY: "server-only",
      NEXCHAT_PUSH_ENCRYPTION_KEY: Buffer.alloc(32, 1).toString("base64"),
      SUPABASE_ANON_KEY: "public-anon"
    },
    fetchImpl: async () => { throw new Error("unexpected network request"); },
    webPush: { setVapidDetails() {} }
  });
  assert.equal(service.configured, true);
});

test("mention-only push derives recipients from stored mentions and never trusts client recipient IDs", async () => {
  const key = Buffer.alloc(32, 3);
  const calls = [];
  const delivered = [];
  const service = createPushService({
    env: {
      NEXCHAT_PUSH_VAPID_PUBLIC_KEY: "public",
      NEXCHAT_PUSH_VAPID_PRIVATE_KEY: "private",
      NEXCHAT_PUSH_SERVICE_ROLE_KEY: "service-role",
      NEXCHAT_PUSH_ENCRYPTION_KEY: key.toString("base64"),
      SUPABASE_ANON_KEY: "anon"
    },
    webPush: {
      setVapidDetails() {},
      async sendNotification(subscription, payload) { delivered.push({ subscription, payload }); }
    },
    logger: { error() {}, warn() {} },
    fetchImpl: async (url, init = {}) => {
      const parsed = new URL(url);
      calls.push({ path: parsed.pathname, query: parsed.search, method: init.method || "GET" });
      let data = [];
      if (parsed.pathname === "/auth/v1/user") data = { id: "sender-user" };
      else if (parsed.pathname === "/rest/v1/messages") data = [{ id: "123e4567-e89b-12d3-a456-426614174000", chat_id: "chat-1", sender_id: "sender-user", silent: false }];
      else if (parsed.pathname === "/rest/v1/message_mentions") data = [{ mentioned_user_id: "mentioned-user" }];
      else if (parsed.pathname === "/rest/v1/chat_members") data = [{ user_id: "mentioned-user" }];
      else if (parsed.pathname === "/rest/v1/chat_preferences") data = [];
      else if (parsed.pathname === "/rest/v1/push_subscriptions") data = [{
        id: "sub-1",
        user_id: "mentioned-user",
        endpoint_ciphertext: encrypt("https://1.1.1.1/push/token", key),
        p256dh_ciphertext: encrypt("p256dh-example-value", key),
        auth_ciphertext: encrypt("auth-example-value", key)
      }];
      return {
        ok: true,
        status: 200,
        async json() { return data; },
        async text() { return ""; }
      };
    }
  });
  const req = {
    method: "POST",
    headers: { authorization: "Bearer user-token" },
    socket: { remoteAddress: "127.0.0.1" },
    async *[Symbol.asyncIterator]() {
      yield Buffer.from(JSON.stringify({
        messageId: "123e4567-e89b-12d3-a456-426614174000",
        mentionOnly: true,
        recipientIds: ["attacker-chosen-user"]
      }));
    }
  };
  const response = {
    status: 0,
    body: "",
    writeHead(status) { this.status = status; },
    end(body) { this.body = body; }
  };
  await service.handle(req, response, "/push/notify");
  assert.equal(response.status, 200);
  assert.equal(delivered.length, 1);
  assert.equal(calls.some(call => call.path === "/rest/v1/message_mentions"), true);
  assert.equal(calls.some(call => call.path === "/rest/v1/chat_members" && call.query.includes("mentioned-user")), true);
  assert.equal(calls.some(call => call.query.includes("attacker-chosen-user")), false);
});
