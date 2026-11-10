const SUPABASE_ORIGIN = "https://dczdjaqehqaashdkpnqh.supabase.co";
const ALLOWED_PREFIXES = ["/auth/v1/", "/rest/v1/", "/storage/v1/"];
const ALLOWED_METHODS = new Set(["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"]);

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "access-control-allow-origin": "*",
      "access-control-allow-methods": "GET,POST,PUT,PATCH,DELETE,HEAD,OPTIONS",
      "access-control-allow-headers": "authorization, apikey, content-type, prefer, x-upsert, range",
      "access-control-max-age": "86400"
    }
  });
}

export default {
  async fetch(request) {
    const incoming = new URL(request.url);

    if (request.method === "OPTIONS") {
      return json({ ok: true });
    }

    if (incoming.pathname === "/" || incoming.pathname === "/health") {
      return json({
        service: "NEXCHAT API",
        status: "online",
        mode: "supabase-proxy",
        version: "0.1.0"
      });
    }

    if (!ALLOWED_METHODS.has(request.method)) {
      return json({ error: "Method not allowed" }, 405);
    }

    if (!ALLOWED_PREFIXES.some(prefix => incoming.pathname.startsWith(prefix))) {
      return json({ error: "Endpoint not allowed" }, 404);
    }

    // Never accept a caller-supplied upstream host. Only the fixed Supabase project is used.
    const upstreamUrl = new URL(SUPABASE_ORIGIN);
    upstreamUrl.pathname = incoming.pathname;
    upstreamUrl.search = incoming.search;

    const headers = new Headers(request.headers);
    for (const name of [
      "host", "connection", "content-length", "cf-connecting-ip",
      "cf-ray", "cf-visitor", "x-forwarded-for", "x-real-ip"
    ]) headers.delete(name);

    const init = {
      method: request.method,
      headers,
      redirect: "manual"
    };
    if (request.method !== "GET" && request.method !== "HEAD") {
      init.body = request.body;
    }

    try {
      const upstream = await fetch(upstreamUrl.toString(), init);
      const responseHeaders = new Headers(upstream.headers);
      responseHeaders.set("cache-control", "no-store");
      responseHeaders.set("access-control-allow-origin", "*");
      responseHeaders.set("access-control-allow-methods", "GET,POST,PUT,PATCH,DELETE,HEAD,OPTIONS");
      responseHeaders.set("access-control-allow-headers", "authorization, apikey, content-type, prefer, x-upsert, range");
      responseHeaders.set("x-nexchat-api", "0.1.0");

      return new Response(upstream.body, {
        status: upstream.status,
        statusText: upstream.statusText,
        headers: responseHeaders
      });
    } catch {
      return json({ error: "Upstream Supabase is unavailable" }, 502);
    }
  }
};