const assert = require("node:assert/strict");
const { spawn } = require("node:child_process");
const net = require("node:net");
const path = require("node:path");
const { once } = require("node:events");
const { setTimeout: delay } = require("node:timers/promises");
const test = require("node:test");

const apiDir = path.resolve(__dirname, "..");
const serverPath = path.join(apiDir, "server.js");
const mockPath = path.join(apiDir, "test-mocks", "mock-fetch.cjs");

async function getFreePort() {
  const server = net.createServer();
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  const { port } = server.address();
  await new Promise((resolve, reject) => server.close(error => error ? reject(error) : resolve()));
  return port;
}

async function startApi(extraEnv = {}) {
  const port = await getFreePort();
  const child = spawn(process.execPath, [serverPath], {
    cwd: apiDir,
    env: {
      ...process.env,
      PORT: String(port),
      SUPABASE_ANON_KEY: "test-public-key",
      CLOUDFLARE_TURN_KEY_ID: "test-turn-key-id",
      CLOUDFLARE_TURN_KEY_SECRET: "test-turn-key-secret",
      NODE_OPTIONS: [process.env.NODE_OPTIONS, "--require", mockPath].filter(Boolean).join(" "),
      ...extraEnv
    },
    stdio: ["ignore", "ignore", "pipe"]
  });

  let stderr = "";
  child.stderr.setEncoding("utf8");
  child.stderr.on("data", chunk => { stderr += chunk; });

  const baseUrl = "http://127.0.0.1:" + port;
  let ready = false;
  for (let attempt = 0; attempt < 50; attempt += 1) {
    if (child.exitCode !== null) throw new Error("API exited before startup: " + stderr);
    try {
      const response = await fetch(baseUrl + "/health");
      if (response.ok) { ready = true; break; }
    } catch {}
    await delay(100);
  }
  if (!ready) {
    child.kill("SIGTERM");
    throw new Error("API did not become ready: " + stderr);
  }

  return {
    baseUrl,
    async stop() {
      if (child.exitCode === null) {
        child.kill("SIGTERM");
        await Promise.race([once(child, "exit"), delay(2000)]);
      }
    }
  };
}

test("health endpoint reports the API online", async () => {
  const api = await startApi();
  try {
    const response = await fetch(api.baseUrl + "/health");
    assert.equal(response.status, 200);
    assert.equal((await response.json()).status, "online");
  } finally {
    await api.stop();
  }
});

test("TURN endpoint rejects a missing Bearer token", async () => {
  const api = await startApi();
  try {
    const response = await fetch(api.baseUrl + "/webrtc/turn-credentials");
    assert.equal(response.status, 401);
    assert.equal((await response.json()).error, "Authentication required");
  } finally {
    await api.stop();
  }
});

test("TURN endpoint rejects an invalid Supabase session", async () => {
  const api = await startApi();
  try {
    const response = await fetch(api.baseUrl + "/webrtc/turn-credentials", {
      headers: { authorization: "Bearer invalid-token" }
    });
    assert.equal(response.status, 401);
    assert.equal((await response.json()).error, "Invalid or expired session");
  } finally {
    await api.stop();
  }
});

test("TURN endpoint returns short-lived Cloudflare ICE servers for a valid session", async () => {
  const api = await startApi();
  try {
    const response = await fetch(api.baseUrl + "/webrtc/turn-credentials", {
      headers: { authorization: "Bearer test-valid-token" }
    });
    const data = await response.json();
    assert.equal(response.status, 200);
    assert.equal(data.provider, "cloudflare");
    assert.ok(Array.isArray(data.iceServers));
    assert.ok(data.iceServers.some(server => String(server.urls).includes("turn.cloudflare.com")));
    assert.equal(data.expiresIn, 600);
  } finally {
    await api.stop();
  }
});

test("TURN endpoint hides upstream Cloudflare error details", async () => {
  const api = await startApi();
  try {
    const response = await fetch(api.baseUrl + "/webrtc/turn-credentials", {
      headers: { authorization: "Bearer cloudflare-fail-token" }
    });
    const body = await response.text();
    assert.equal(response.status, 502);
    assert.match(body, /Cloudflare TURN credentials are temporarily unavailable/);
    assert.doesNotMatch(body, /mock provider private detail/);
  } finally {
    await api.stop();
  }
});

test("static TURN configuration remains available without Cloudflare keys", async () => {
  const api = await startApi({
    CLOUDFLARE_TURN_KEY_ID: "",
    CLOUDFLARE_TURN_KEY_SECRET: "",
    NEXCHAT_TURN_PROVIDER: "static",
    NEXCHAT_TURN_URLS: "turn:turn.example.test:3478",
    NEXCHAT_TURN_USERNAME: "test-user",
    NEXCHAT_TURN_PASSWORD: "test-password"
  });
  try {
    const response = await fetch(api.baseUrl + "/webrtc/turn-credentials", {
      headers: { authorization: "Bearer test-valid-token" }
    });
    const data = await response.json();
    assert.equal(response.status, 200);
    assert.equal(data.provider, "static");
    assert.ok(data.iceServers.some(server => server.username === "test-user" && server.credential === "test-password"));
  } finally {
    await api.stop();
  }
});


test("auth API requests are throttled per source IP", async () => {
  const api = await startApi({
    NEXCHAT_RATE_AUTH_IP_LIMIT: "2",
    NEXCHAT_RATE_IP_LIMIT: "20"
  });
  try {
    const first = await fetch(api.baseUrl + "/auth/v1/health");
    const second = await fetch(api.baseUrl + "/auth/v1/health");
    const third = await fetch(api.baseUrl + "/auth/v1/health");
    assert.equal(first.status, 200);
    assert.equal(second.status, 200);
    assert.equal(third.status, 429);
    assert.equal(third.headers.get("retry-after"), "60");
  } finally {
    await api.stop();
  }
});

test("REST API requests are throttled by a hash of the bearer session", async () => {
  const api = await startApi({
    NEXCHAT_RATE_REST_LIMIT: "2",
    NEXCHAT_RATE_IP_LIMIT: "20"
  });
  try {
    const url = api.baseUrl + "/rest/v1/profiles";
    const headers = { authorization: "Bearer session-token-one" };
    assert.equal((await fetch(url, { headers })).status, 200);
    assert.equal((await fetch(url, { headers })).status, 200);
    const limited = await fetch(url, { headers });
    assert.equal(limited.status, 429);
    assert.equal(limited.headers.get("x-nexchat-ratelimit"), "exceeded");

    const separateSession = await fetch(url, {
      headers: { authorization: "Bearer session-token-two" }
    });
    assert.equal(separateSession.status, 200);
  } finally {
    await api.stop();
  }
});
