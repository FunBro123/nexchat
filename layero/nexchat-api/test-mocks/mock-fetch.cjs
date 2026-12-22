const { URL } = require("node:url");

globalThis.fetch = async (input, init = {}) => {
  const url = new URL(typeof input === "string" ? input : (input.url || input.toString()));
  const headers = new Headers(init.headers || {});

  if (url.hostname === "dczdjaqehqaashdkpnqh.supabase.co" && url.pathname === "/auth/v1/user") {
    const authorization = headers.get("authorization") || "";
    if (authorization === "Bearer test-valid-token") {
      return Response.json({ id: "test-user-123" }, { status: 200 });
    }
    if (authorization === "Bearer cloudflare-fail-token") {
      return Response.json({ id: "test-user-fail" }, { status: 200 });
    }
    return Response.json({ message: "Unauthorized" }, { status: 401 });
  }

  if (url.hostname === "dczdjaqehqaashdkpnqh.supabase.co" && url.pathname === "/auth/v1/health") {
    return Response.json({ status: "ok" }, { status: 200 });
  }

  if (url.hostname === "dczdjaqehqaashdkpnqh.supabase.co" && (
    url.pathname.startsWith("/rest/v1/") || url.pathname.startsWith("/storage/v1/")
  )) {
    return Response.json({ ok: true }, { status: 200 });
  }

  if (url.hostname === "rtc.live.cloudflare.com") {
    const body = JSON.parse(init.body || "{}");
    if (body.customIdentifier === "nexchat:test-user-fail") {
      return new Response("mock provider private detail", { status: 503 });
    }
    return Response.json({
      iceServers: [
        { urls: ["stun:stun.cloudflare.com:3478"] },
        {
          urls: ["turn:turn.cloudflare.com:3478?transport=udp"],
          username: "temporary-test-user",
          credential: "temporary-test-password"
        }
      ]
    }, { status: 201 });
  }

  throw new Error("Unexpected outbound request in API test: " + url.origin + url.pathname);
};
