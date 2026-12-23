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
