const http = require("node:http");
const { Readable } = require("node:stream");
const crypto = require("node:crypto");
const { createPushService } = require("./push-service.cjs");
const pushService = createPushService();

const SUPABASE_ORIGIN = "https://dczdjaqehqaashdkpnqh.supabase.co";
const ALLOWED_PREFIXES = ["/auth/v1/", "/rest/v1/", "/storage/v1/"];
const ALLOWED_METHODS = new Set(["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"]);
const PORT = Number(process.env.PORT || 3000);
const SUPABASE_PUBLIC_KEY = process.env.SUPABASE_ANON_KEY || process.env.SUPABASE_PUBLISHABLE_KEY || "";
const TURN_URLS = (process.env.NEXCHAT_TURN_URLS || "").split(/[;,]/).map(value => value.trim()).filter(value => /^turns?:/i.test(value));
const TURN_REST_SECRET = process.env.NEXCHAT_TURN_REST_SECRET || "";
const TURN_PROVIDER = (process.env.NEXCHAT_TURN_PROVIDER || "rest").trim().toLowerCase();
const TURN_STATIC_USERNAME = process.env.NEXCHAT_TURN_USERNAME || "";
const TURN_STATIC_PASSWORD = process.env.NEXCHAT_TURN_PASSWORD || "";
const TURN_CREDENTIAL_TTL = Math.min(Math.max(Number(process.env.NEXCHAT_TURN_CREDENTIAL_TTL || 600), 120), 3600);
const CLOUDFLARE_TURN_KEY_ID = process.env.CLOUDFLARE_TURN_KEY_ID || "";
const CLOUDFLARE_TURN_KEY_SECRET = process.env.CLOUDFLARE_TURN_KEY_SECRET || "";
const turnRate = new Map();
const proxyRate = new Map();
const RATE_WINDOW_MS = Math.max(1000, Number(process.env.NEXCHAT_RATE_WINDOW_MS || 60000));
const API_IP_LIMIT = Math.max(1, Number(process.env.NEXCHAT_RATE_IP_LIMIT || 12000));
const AUTH_IP_LIMIT = Math.max(1, Number(process.env.NEXCHAT_RATE_AUTH_IP_LIMIT || 180));
const REST_SESSION_LIMIT = Math.max(1, Number(process.env.NEXCHAT_RATE_REST_LIMIT || 300));
const STORAGE_SESSION_LIMIT = Math.max(1, Number(process.env.NEXCHAT_RATE_STORAGE_LIMIT || 60));

function getClientIp(req) {
  return (req.socket.remoteAddress || "unknown").replace(/^::ffff:/, "");
}

function allowTurnRequest(ip) {
  const now = Date.now();
  const entry = turnRate.get(ip);
  if (!entry || now - entry.startedAt > 60000) {
    turnRate.set(ip, { startedAt: now, count: 1 });
    if (turnRate.size > 2000) {
      for (const [key, value] of turnRate) if (now - value.startedAt > 60000) turnRate.delete(key);
    }
    return true;
  }
  entry.count += 1;
  return entry.count <= 30;
}

function allowRate(map, key, limit) {
  const now = Date.now();
  let entry = map.get(key);
  if (!entry || now - entry.startedAt >= RATE_WINDOW_MS) {
    entry = { startedAt: now, count: 0 };
    map.set(key, entry);
  }
  entry.count += 1;
  if (map.size > 10000) {
    for (const [storedKey, value] of map) {
      if (now - value.startedAt >= RATE_WINDOW_MS) map.delete(storedKey);
    }
  }
  return entry.count <= limit;
}

function allowProxyRequest(req, pathname) {
  const ip = getClientIp(req);
  if (!allowRate(proxyRate, `ip:${ip}`, API_IP_LIMIT)) return false;

  if (pathname.startsWith("/auth/v1/")) {
    return allowRate(proxyRate, `auth:${ip}`, AUTH_IP_LIMIT);
  }

  const category = pathname.startsWith("/storage/v1/") ? "storage" : "rest";
  const limit = category === "storage" ? STORAGE_SESSION_LIMIT : REST_SESSION_LIMIT;
  const bearer = (req.headers.authorization || "").match(/^Bearer\s+(.+)$/i)?.[1];
  const fingerprint = bearer
    ? crypto.createHash("sha256").update(bearer).digest("hex").slice(0, 24)
    : "anonymous";
  return allowRate(proxyRate, `${category}:${ip}:${fingerprint}`, limit);
}

async function issueTurnCredentials(req, res) {
  if (!allowTurnRequest(getClientIp(req))) {
    return sendJson(res, 429, { error: "Too many TURN credential requests" });
  }
  const authorization = req.headers.authorization || "";
  const match = authorization.match(/^Bearer\s+(.+)$/i);
  if (!match) return sendJson(res, 401, { error: "Authentication required" });

  try {
    const authResponse = await fetch(`${SUPABASE_ORIGIN}/auth/v1/user`, {
      headers: { apikey: SUPABASE_PUBLIC_KEY, authorization: `Bearer ${match[1]}` }
    });
    if (!authResponse.ok) return sendJson(res, 401, { error: "Invalid or expired session" });
    const authUser = await authResponse.json();
    if (!authUser || typeof authUser.id !== "string" || !authUser.id) {
      return sendJson(res, 401, { error: "Invalid user session" });
    }

    // Cloudflare Realtime TURN is optional and takes priority when its server-side key is configured.
    if (CLOUDFLARE_TURN_KEY_ID && CLOUDFLARE_TURN_KEY_SECRET) {
      const response = await fetch(
        `https://rtc.live.cloudflare.com/v1/turn/keys/${encodeURIComponent(CLOUDFLARE_TURN_KEY_ID)}/credentials/generate-ice-servers`,
        {
          method: "POST",
          headers: {
            authorization: `Bearer ${CLOUDFLARE_TURN_KEY_SECRET}`,
            "content-type": "application/json"
          },
          body: JSON.stringify({
            ttl: TURN_CREDENTIAL_TTL,
            customIdentifier: `nexchat:${authUser.id}`
          })
        }
      );
      if (!response.ok) {
        const detail = await response.text().catch(() => "");
        console.error("Cloudflare TURN credential request failed:", response.status, detail.slice(0, 300));
        return sendJson(res, 502, { error: "Cloudflare TURN credentials are temporarily unavailable" });
      }
      const data = await response.json();
      if (!Array.isArray(data.iceServers) || data.iceServers.length === 0) {
        return sendJson(res, 502, { error: "Cloudflare returned an invalid ICE server configuration" });
      }
      return sendJson(res, 200, { iceServers: data.iceServers, expiresIn: TURN_CREDENTIAL_TTL, provider: "cloudflare" });
    }

    // Preserve the existing static and coturn providers as fallbacks.
    const staticProvider = TURN_PROVIDER === "static" || TURN_PROVIDER === "expressturn";
    const restProvider = TURN_PROVIDER === "rest" || TURN_PROVIDER === "coturn";
    if (!staticProvider && !restProvider) {
      return sendJson(res, 503, { error: "Unsupported TURN provider configuration" });
    }
    if (TURN_URLS.length === 0 || (staticProvider && (!TURN_STATIC_USERNAME || !TURN_STATIC_PASSWORD)) || (restProvider && !TURN_REST_SECRET)) {
      return sendJson(res, 503, { error: "TURN is not configured" });
    }

    let turnServers;
    let expiresAt;
    if (staticProvider) {
      turnServers = TURN_URLS.map(url => ({
        urls: url,
        username: TURN_STATIC_USERNAME,
        credential: TURN_STATIC_PASSWORD
      }));
      expiresAt = null;
    } else {
      expiresAt = Math.floor(Date.now() / 1000) + TURN_CREDENTIAL_TTL;
      const username = `${expiresAt}:${authUser.id}`;
      const credential = crypto.createHmac("sha1", TURN_REST_SECRET).update(username).digest("base64");
      turnServers = TURN_URLS.map(url => ({ urls: url, username, credential }));
    }
    return sendJson(res, 200, {
      iceServers: [
        ...turnServers,
        { urls: "stun:stun.l.google.com:19302" },
        { urls: "stun:stun.cloudflare.com:3478" }
      ],
      expiresAt,
      provider: TURN_PROVIDER
    });
  } catch (error) {
    console.error("TURN credential generation failed:", error?.message || error);
    return sendJson(res, 502, { error: "Could not generate TURN credentials" });
  }
}
const CORS_HEADERS = "authorization, apikey, content-type, prefer, x-upsert, range, x-client-info, x-supabase-api-version, accept-profile, content-profile, content-range, cache-control, x-nexchat-client";

function sendJson(res, status, value, extraHeaders = {}) {
  const body = JSON.stringify(value);
  res.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "content-length": Buffer.byteLength(body),
    "cache-control": "no-store",
    "access-control-allow-origin": "*",
    "access-control-allow-methods": "GET,POST,PUT,PATCH,DELETE,HEAD,OPTIONS",
    "access-control-allow-headers": CORS_HEADERS,
    "access-control-expose-headers": "content-range, x-nexchat-api",
    "access-control-max-age": "86400",
    ...extraHeaders
  });
  res.end(body);
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, "http://localhost");

  if (req.method === "OPTIONS") {
    res.writeHead(204, {
      "access-control-allow-origin": "*",
      "access-control-allow-methods": "GET,POST,PUT,PATCH,DELETE,HEAD,OPTIONS",
      "access-control-allow-headers": CORS_HEADERS,
      "access-control-max-age": "86400"
    });
    return res.end();
  }

  if (url.pathname === "/webrtc/turn-credentials") {
    if (req.method !== "GET") return sendJson(res, 405, { error: "Method not allowed" });
    return issueTurnCredentials(req, res);
  }

  if (url.pathname === "/internal/scheduled-messages/run") {
    if (req.method !== "POST") return sendJson(res, 405, { error: "Method not allowed" });
    const configuredSecret = process.env.NEXCHAT_SCHEDULER_SECRET || "";
    const serviceKey = process.env.SUPABASE_SERVICE_ROLE_KEY || process.env.NEXCHAT_PUSH_SERVICE_ROLE_KEY || "";
    const suppliedSecret = (req.headers.authorization || "").replace(/^Bearer\s+/i, "");
    if (!configuredSecret || !serviceKey || suppliedSecret.length !== configuredSecret.length ||
        !crypto.timingSafeEqual(Buffer.from(suppliedSecret), Buffer.from(configuredSecret))) {
      return sendJson(res, 401, { error: "Unauthorized" });
    }
    try {
      const response = await fetch(SUPABASE_ORIGIN + "/rest/v1/rpc/dispatch_due_scheduled_messages", {
        method: "POST",
        headers: {
          apikey: serviceKey,
          authorization: "Bearer " + serviceKey,
          "content-type": "application/json"
        },
        body: JSON.stringify({ p_limit: 50 })
      });
      if (!response.ok) {
        const detail = await response.text().catch(() => "");
        console.error("Scheduled message dispatch failed:", response.status, detail.slice(0, 300));
        return sendJson(res, 502, { error: "Scheduled message dispatch failed" });
      }
      const dispatched = await response.json();
      return sendJson(res, 200, { ok: true, dispatched: Array.isArray(dispatched) ? dispatched.length : 0 });
    } catch (error) {
      console.error("Scheduled message dispatch error:", error?.message || error);
      return sendJson(res, 502, { error: "Scheduled message dispatch unavailable" });
    }
  }

  if (await pushService.handle(req, res, url.pathname)) return;

  if (url.pathname === "/config") {
    if (!SUPABASE_PUBLIC_KEY) return sendJson(res, 503, { error: "NEXCHAT public Supabase key is not configured" });
    return sendJson(res, 200, { supabaseUrl: SUPABASE_ORIGIN, supabaseKey: SUPABASE_PUBLIC_KEY });
  }

  if (url.pathname === "/" || url.pathname === "/health") {
    return sendJson(res, 200, {
      service: "NEXCHAT API",
      status: "online",
      mode: "supabase-proxy",
      version: "0.1.0"
    });
  }

  if (!ALLOWED_METHODS.has(req.method)) {
    return sendJson(res, 405, { error: "Method not allowed" });
  }

  if (!ALLOWED_PREFIXES.some(prefix => url.pathname.startsWith(prefix))) {
    return sendJson(res, 404, { error: "Endpoint not allowed" });
  }

  if (!allowProxyRequest(req, url.pathname)) {
    return sendJson(res, 429, { error: "Too many requests. Please retry shortly." }, {
      "retry-after": String(Math.ceil(RATE_WINDOW_MS / 1000)),
      "x-nexchat-ratelimit": "exceeded"
    });
  }

  const upstreamUrl = new URL(SUPABASE_ORIGIN);
  upstreamUrl.pathname = url.pathname;
  upstreamUrl.search = url.search;

  const headers = new Headers();
  for (const [name, value] of Object.entries(req.headers)) {
    if (value === undefined) continue;
    const lower = name.toLowerCase();
    if (["host", "connection", "content-length", "transfer-encoding", "cf-connecting-ip", "cf-ray", "cf-visitor", "x-forwarded-for", "x-real-ip"].includes(lower)) continue;
    if (Array.isArray(value)) headers.set(name, value.join(", "));
    else headers.set(name, value);
  }

  try {
    const init = { method: req.method, headers, redirect: "manual" };
    if (req.method !== "GET" && req.method !== "HEAD") {
      init.body = Readable.toWeb(req);
      init.duplex = "half";
    }

    const upstream = await fetch(upstreamUrl, init);
    const responseHeaders = new Headers(upstream.headers);
    for (const name of ["content-length", "connection", "transfer-encoding", "content-encoding"]) {
      responseHeaders.delete(name);
    }
    responseHeaders.set("cache-control", "no-store");
    responseHeaders.set("access-control-allow-origin", "*");
    responseHeaders.set("access-control-allow-methods", "GET,POST,PUT,PATCH,DELETE,HEAD,OPTIONS");
    responseHeaders.set("access-control-allow-headers", CORS_HEADERS);
    responseHeaders.set("access-control-expose-headers", "content-range, x-nexchat-api");
    responseHeaders.set("x-nexchat-api", "0.1.0");

    res.writeHead(upstream.status, Object.fromEntries(responseHeaders.entries()));
    if (!upstream.body || req.method === "HEAD") return res.end();
    Readable.fromWeb(upstream.body).pipe(res);
  } catch (error) {
    if (!res.headersSent) sendJson(res, 502, { error: "Upstream Supabase is unavailable" });
    else res.destroy();
  }
});

server.listen(PORT, "0.0.0.0", () => {
  console.log(`NEXCHAT API proxy listening on 0.0.0.0:${PORT}`);
});
