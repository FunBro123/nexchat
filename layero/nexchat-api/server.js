const http = require("node:http");
const { Readable } = require("node:stream");

const SUPABASE_ORIGIN = "https://dczdjaqehqaashdkpnqh.supabase.co";
const ALLOWED_PREFIXES = ["/auth/v1/", "/rest/v1/", "/storage/v1/"];
const ALLOWED_METHODS = new Set(["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"]);
const PORT = Number(process.env.PORT || 3000);
const SUPABASE_PUBLIC_KEY = process.env.SUPABASE_ANON_KEY || process.env.SUPABASE_PUBLISHABLE_KEY || "";
const CORS_HEADERS = "authorization, apikey, content-type, prefer, x-upsert, range, x-client-info, x-supabase-api-version, accept-profile, content-profile, content-range, cache-control, x-nexchat-client";

function sendJson(res, status, value) {
  const body = JSON.stringify(value);
  res.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "content-length": Buffer.byteLength(body),
    "cache-control": "no-store",
    "access-control-allow-origin": "*",
    "access-control-allow-methods": "GET,POST,PUT,PATCH,DELETE,HEAD,OPTIONS",
    "access-control-allow-headers": CORS_HEADERS,
    "access-control-expose-headers": "content-range, x-nexchat-api",
    "access-control-max-age": "86400"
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
