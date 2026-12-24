const crypto = require("node:crypto");
const dns = require("node:dns").promises;
const net = require("node:net");

const SUPABASE_ORIGIN = "https://dczdjaqehqaashdkpnqh.supabase.co";
const MAX_BODY_BYTES = 16 * 1024;
const pushRate = new Map();
function allowPushRequest(req) {
  const ip = (req.socket.remoteAddress || "unknown").replace(/^::ffff:/, "");
  const now = Date.now();
  let entry = pushRate.get(ip);
  if (!entry || now - entry.startedAt >= 60_000) {
    entry = { startedAt: now, count: 0 };
    pushRate.set(ip, entry);
  }
  entry.count += 1;
  if (pushRate.size > 2000) {
    for (const [key, value] of pushRate) if (now - value.startedAt >= 60_000) pushRate.delete(key);
  }
  return entry.count <= 120;
}

function json(res, status, value) {
  const body = JSON.stringify(value);
  res.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
    "access-control-allow-origin": "*",
    "access-control-allow-methods": "GET,POST,DELETE,OPTIONS",
    "access-control-allow-headers": "authorization,content-type,apikey,x-nexchat-client"
  });
  res.end(body);
}

async function readJson(req) {
  const chunks = [];
  let size = 0;
  for await (const chunk of req) {
    size += chunk.length;
    if (size > MAX_BODY_BYTES) throw Object.assign(new Error("Request body too large"), { status: 413 });
    chunks.push(chunk);
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString("utf8"));
  } catch {
    throw Object.assign(new Error("Invalid JSON body"), { status: 400 });
  }
}

function encrypt(value, key) {
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv("aes-256-gcm", key, iv);
  const encrypted = Buffer.concat([cipher.update(value, "utf8"), cipher.final()]);
  return [iv, cipher.getAuthTag(), encrypted].map(part => part.toString("base64url")).join(".");
}

function decrypt(value, key) {
  const [iv, tag, encrypted] = String(value).split(".").map(part => Buffer.from(part, "base64url"));
  if (!iv || iv.length !== 12 || !tag || tag.length !== 16 || !encrypted) throw new Error("Invalid encrypted push credential");
  const decipher = crypto.createDecipheriv("aes-256-gcm", key, iv);
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(encrypted), decipher.final()]).toString("utf8");
}

function isPrivateAddress(address) {
  const family = net.isIP(address);
  if (family === 4) {
    const p = address.split(".").map(Number);
    return p[0] === 0 || p[0] === 10 || p[0] === 127 || p[0] >= 224 ||
      (p[0] === 169 && p[1] === 254) ||
      (p[0] === 172 && p[1] >= 16 && p[1] <= 31) ||
      (p[0] === 192 && (p[1] === 168 || p[1] === 0)) ||
      (p[0] === 100 && p[1] >= 64 && p[1] <= 127) ||
      (p[0] === 198 && (p[1] === 18 || p[1] === 19)) ||
      (p[0] === 203 && p[1] === 0 && p[2] === 113);
  }
  if (family === 6) {
    const ip = address.toLowerCase();
    return ip === "::" || ip === "::1" || ip.startsWith("fc") || ip.startsWith("fd") ||
      /^fe[89ab]/.test(ip) || ip.startsWith("ff") || ip.startsWith("::ffff:");
  }
  return true;
}

async function validateEndpoint(endpoint) {
  let parsed;
  try { parsed = new URL(endpoint); } catch { return false; }
  if (parsed.protocol !== "https:" || parsed.username || parsed.password || parsed.port && parsed.port !== "443") return false;
  const host = parsed.hostname.toLowerCase();
  if (!host || host === "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) return false;
  if (net.isIP(host)) return !isPrivateAddress(host);
  try {
    const addresses = await dns.lookup(host, { all: true, verbatim: true });
    return addresses.length > 0 && addresses.every(item => !isPrivateAddress(item.address));
  } catch {
    return false;
  }
}

function createPushService({ env = process.env, fetchImpl = fetch, webPush = require("web-push"), logger = console } = {}) {
  const publicKey = env.NEXCHAT_PUSH_VAPID_PUBLIC_KEY || "";
  const privateKey = env.NEXCHAT_PUSH_VAPID_PRIVATE_KEY || "";
  const subject = env.NEXCHAT_PUSH_VAPID_SUBJECT || "mailto:security@nexchat.app";
  const serviceKey = env.NEXCHAT_PUSH_SERVICE_ROLE_KEY || "";
  const encryptionRaw = env.NEXCHAT_PUSH_ENCRYPTION_KEY || "";
  const encryptionKey = Buffer.from(encryptionRaw, "base64");
  const anonKey = env.SUPABASE_ANON_KEY || env.SUPABASE_PUBLISHABLE_KEY || "";
  let vapidValid = false;
  if (publicKey && privateKey) {
    try {
      webPush.setVapidDetails(subject, publicKey, privateKey);
      vapidValid = true;
    } catch (error) {
      logger.error("Invalid NEXCHAT VAPID configuration:", error?.message || error);
    }
  }
  const storageConfigured = Boolean(serviceKey && encryptionKey.length === 32);
  let firebaseMessaging = null;
  let firebaseConfigured = false;
  const firebaseProjectId = env.FIREBASE_PROJECT_ID || "nexchat-4cc38";
  if (storageConfigured && env.FIREBASE_SERVICE_ACCOUNT_JSON) {
    try {
      const account = JSON.parse(env.FIREBASE_SERVICE_ACCOUNT_JSON);
      if (account.project_id !== firebaseProjectId || !account.client_email || !account.private_key) {
        throw new Error("Firebase service account does not match configured project");
      }
      const { getApps, initializeApp, cert } = require("firebase-admin/app");
      const { getMessaging } = require("firebase-admin/messaging");
      const app = getApps().find(item => item.name === "nexchat-fcm") ||
        initializeApp({ credential: cert(account), projectId: firebaseProjectId }, "nexchat-fcm");
      firebaseMessaging = getMessaging(app);
      firebaseConfigured = true;
    } catch (error) {
      logger.error("Firebase Admin initialization failed:", error?.message || error);
    }
  }
  const webPushConfigured = Boolean(vapidValid && storageConfigured);
  const configured = webPushConfigured;

  async function authenticate(req) {
    const token = (req.headers.authorization || "").match(/^Bearer\s+(.+)$/i)?.[1];
    if (!token || !anonKey) return null;
    const response = await fetchImpl(SUPABASE_ORIGIN + "/auth/v1/user", {
      headers: { apikey: anonKey, authorization: "Bearer " + token }
    });
    if (!response.ok) return null;
    const user = await response.json();
    return typeof user.id === "string" && user.id ? { id: user.id, token } : null;
  }

  async function db(path, init = {}) {
    const response = await fetchImpl(SUPABASE_ORIGIN + path, {
      ...init,
      headers: {
        apikey: serviceKey,
        authorization: "Bearer " + serviceKey,
        "content-type": "application/json",
        ...(init.headers || {})
      }
    });
    if (!response.ok) {
      const detail = await response.text().catch(() => "");
      const error = new Error("Push storage request failed: " + response.status);
      error.status = response.status;
      error.detail = detail.slice(0, 200);
      throw error;
    }
    if (response.status === 204) return null;
    return response.json();
  }

  async function handle(req, res, pathname) {
    if (pathname === "/push/config" && req.method === "GET") {
      return json(res, 200, { enabled: webPushConfigured, vapidPublicKey: webPushConfigured ? publicKey : null });
    }
    if (!["/push/register", "/push/unregister", "/push/fcm/register", "/push/fcm/unregister", "/push/notify"].includes(pathname)) return false;
    if (req.method !== "POST") {
      json(res, 405, { error: "Method not allowed" });
      return true;
    }
    if (!allowPushRequest(req)) {
      json(res, 429, { error: "Too many push requests. Please retry shortly." });
      return true;
    }
    if (!storageConfigured || (pathname === "/push/notify" && !webPushConfigured && !firebaseConfigured) ||
        (pathname === "/push/register" && !webPushConfigured)) {
      json(res, 503, { error: "Push storage or delivery is not configured on the server" });
      return true;
    }

    try {
      const user = await authenticate(req);
      if (!user) {
        json(res, 401, { error: "Authentication required" });
        return true;
      }
      const body = await readJson(req);

      if (pathname === "/push/fcm/register") {
        const token = typeof body.token === "string" ? body.token.trim() : "";
        if (!storageConfigured || token.length < 100 || token.length > 4096 || /[\r\n\0]/.test(token)) {
          json(res, 400, { error: "Invalid FCM registration token" });
          return true;
        }
        const tokenHash = crypto.createHash("sha256").update(token).digest("hex");
        await db("/rest/v1/fcm_device_tokens?on_conflict=user_id,token_hash", {
          method: "POST",
          headers: { prefer: "resolution=merge-duplicates,return=minimal" },
          body: JSON.stringify({
            user_id: user.id,
            token_hash: tokenHash,
            token_ciphertext: encrypt(token, encryptionKey),
            platform: body.platform === "web" ? "web" : "android",
            updated_at: new Date().toISOString()
          })
        });
        json(res, 200, { ok: true });
        return true;
      }

      if (pathname === "/push/fcm/unregister") {
        const token = typeof body.token === "string" ? body.token.trim() : "";
        if (token.length < 100 || token.length > 4096) {
          json(res, 400, { error: "Invalid FCM registration token" });
          return true;
        }
        const tokenHash = crypto.createHash("sha256").update(token).digest("hex");
        await db("/rest/v1/fcm_device_tokens?user_id=eq." + encodeURIComponent(user.id) +
          "&token_hash=eq." + tokenHash, { method: "DELETE" });
        json(res, 200, { ok: true });
        return true;
      }

      if (pathname === "/push/register") {
        const endpoint = typeof body.endpoint === "string" ? body.endpoint : "";
        const platform = body.platform;
        const p256dh = body.keys?.p256dh;
        const auth = body.keys?.auth;
        if (!["web", "android_unifiedpush"].includes(platform) ||
            endpoint.length < 20 || endpoint.length > 1000 ||
            typeof p256dh !== "string" || p256dh.length < 20 || p256dh.length > 256 ||
            typeof auth !== "string" || auth.length < 16 || auth.length > 256 ||
            !await validateEndpoint(endpoint)) {
          json(res, 400, { error: "Invalid push subscription" });
          return true;
        }
        const endpointHash = crypto.createHash("sha256").update(endpoint).digest("hex");
        await db("/rest/v1/push_subscriptions?on_conflict=user_id,platform,endpoint_hash", {
          method: "POST",
          headers: { prefer: "resolution=merge-duplicates,return=minimal" },
          body: JSON.stringify({
            user_id: user.id,
            platform,
            endpoint_hash: endpointHash,
            endpoint_ciphertext: encrypt(endpoint, encryptionKey),
            p256dh_ciphertext: encrypt(p256dh, encryptionKey),
            auth_ciphertext: encrypt(auth, encryptionKey),
            updated_at: new Date().toISOString()
          })
        });
        json(res, 200, { ok: true });
        return true;
      }

      if (pathname === "/push/unregister") {
        const endpoint = typeof body.endpoint === "string" ? body.endpoint : "";
        if (endpoint.length < 20 || endpoint.length > 1000) {
          json(res, 400, { error: "Invalid push endpoint" });
          return true;
        }
        const endpointHash = crypto.createHash("sha256").update(endpoint).digest("hex");
        await db("/rest/v1/push_subscriptions?user_id=eq." + encodeURIComponent(user.id) +
          "&endpoint_hash=eq." + endpointHash, { method: "DELETE" });
        json(res, 200, { ok: true });
        return true;
      }

      const messageId = typeof body.messageId === "string" ? body.messageId : "";
      if (!/^[0-9a-f]{8}-[0-9a-f-]{27}$/i.test(messageId)) {
        json(res, 400, { error: "Invalid message id" });
        return true;
      }
      const messages = await db("/rest/v1/messages?select=id,chat_id,sender_id,silent&id=eq." + messageId + "&limit=1");
      const message = messages?.[0];
      if (!message || message.sender_id !== user.id) {
        json(res, 404, { error: "Message not found" });
        return true;
      }
      if (message.silent === true) {
        json(res, 200, { ok: true, delivered: 0, suppressed: "silent" });
        return true;
      }
      const members = await db("/rest/v1/chat_members?select=user_id&chat_id=eq." + encodeURIComponent(message.chat_id) +
        "&user_id=neq." + encodeURIComponent(user.id));
      const recipientIds = [...new Set((members || []).map(row => row.user_id).filter(Boolean))];
      if (!recipientIds.length) {
        json(res, 200, { ok: true, delivered: 0 });
        return true;
      }
      const inList = "(" + recipientIds.map(id => encodeURIComponent(id)).join(",") + ")";
      const preferences = await db("/rest/v1/chat_preferences?select=user_id,notifications_enabled&chat_id=eq." +
        encodeURIComponent(message.chat_id) + "&user_id=in." + encodeURIComponent(inList));
      const muted = new Set((preferences || []).filter(row => row.notifications_enabled === false).map(row => row.user_id));
      const activeIds = recipientIds.filter(id => !muted.has(id));
      if (!activeIds.length) {
        json(res, 200, { ok: true, delivered: 0 });
        return true;
      }
      const targetList = "(" + activeIds.map(id => encodeURIComponent(id)).join(",") + ")";
      const subscriptions = webPushConfigured
        ? await db("/rest/v1/push_subscriptions?select=id,user_id,endpoint_ciphertext,p256dh_ciphertext,auth_ciphertext&user_id=in." +
          encodeURIComponent(targetList))
        : [];
      const fcmTokens = firebaseConfigured
        ? await db("/rest/v1/fcm_device_tokens?select=id,user_id,token_ciphertext&user_id=in." + encodeURIComponent(targetList))
        : [];
      const payload = JSON.stringify({ type: "sync", chatId: message.chat_id, messageId: message.id });
      let delivered = 0;
      const expired = [];
      const expiredFcm = [];
      if (firebaseMessaging && fcmTokens.length) {
        const tokens = fcmTokens.map(row => ({ row, token: decrypt(row.token_ciphertext, encryptionKey) }));
        for (let offset = 0; offset < tokens.length; offset += 500) {
          const chunk = tokens.slice(offset, offset + 500);
          try {
            const result = await firebaseMessaging.sendEachForMulticast({
              tokens: chunk.map(item => item.token),
              notification: { title: "NEXCHAT", body: "У вас новое сообщение" },
              data: { type: "sync", chatId: String(message.chat_id), messageId: String(message.id) },
              android: { priority: "high", ttl: 60 * 1000 }
            });
            delivered += result.successCount;
            result.responses.forEach((response, index) => {
              if (!response.success && [
                "messaging/registration-token-not-registered",
                "messaging/invalid-registration-token"
              ].includes(response.error?.code)) expiredFcm.push(chunk[index].row.id);
              else if (!response.success) logger.warn("FCM delivery failed:", response.error?.code || "unknown");
            });
          } catch (error) {
            logger.warn("FCM multicast failed:", error?.message || "unknown");
          }
        }
      }
      for (const row of subscriptions || []) {
        try {
          const endpoint = decrypt(row.endpoint_ciphertext, encryptionKey);
          if (!await validateEndpoint(endpoint)) {
            expired.push(row.id);
            continue;
          }
          await webPush.sendNotification({
            endpoint,
            keys: {
              p256dh: decrypt(row.p256dh_ciphertext, encryptionKey),
              auth: decrypt(row.auth_ciphertext, encryptionKey)
            }
          }, payload, { TTL: 60, urgency: "normal", timeout: 8000 });
          delivered += 1;
          await db("/rest/v1/push_subscriptions?id=eq." + encodeURIComponent(row.id), {
            method: "PATCH",
            body: JSON.stringify({ last_success_at: new Date().toISOString() })
          });
        } catch (error) {
          if (error?.statusCode === 404 || error?.statusCode === 410) expired.push(row.id);
          else logger.warn("Push delivery failed:", error?.statusCode || error?.message || "unknown");
        }
      }
      if (expired.length) {
        await db("/rest/v1/push_subscriptions?id=in." + encodeURIComponent("(" + expired.join(",") + ")"), { method: "DELETE" });
      }
      if (expiredFcm.length) {
        await db("/rest/v1/fcm_device_tokens?id=in." + encodeURIComponent("(" + expiredFcm.join(",") + ")"), { method: "DELETE" });
      }
      json(res, 200, { ok: true, delivered });
      return true;
    } catch (error) {
      logger.error("Push request failed:", error?.message || error);
      json(res, error.status === 413 ? 413 : error.status === 400 ? 400 : 502, {
        error: error.status === 400 || error.status === 413 ? error.message : "Push service is temporarily unavailable"
      });
      return true;
    }
  }

  return { configured, webPushConfigured, firebaseConfigured, handle };
}

module.exports = { createPushService, encrypt, decrypt, validateEndpoint, isPrivateAddress };
