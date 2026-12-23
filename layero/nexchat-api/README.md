# NEXCHAT API proxy for Layero

This folder contains a Node.js proxy intended for deployment on Layero's permanent Free plan.

## What it does

- Exposes `/health` for a simple health check.
- Proxies only Supabase Auth, REST/PostgREST, and Storage paths.
- Uses a fixed Supabase origin; it is not an arbitrary open proxy.
- Forwards the app's public anon key and the signed-in user's bearer token.
- Does not contain a service-role key and does not bypass Supabase RLS.
- Streams request and response bodies so Storage uploads are not intentionally buffered in memory.
- Applies in-process request throttles: auth by source IP, REST and Storage by source IP plus a one-way hash of the bearer token, and a high per-IP ceiling.

## Deploy

1. Sign in at https://app.layero.ru/ and create a project from the GitHub repository `FunBro123/nexchat`.
2. Set the project root/directory to `layero/nexchat-api`.
3. Select the Free plan and ensure no paid add-ons or overage billing are enabled.
4. Deploy the project.
5. In the Layero service settings, add an environment variable named `SUPABASE_ANON_KEY` and set its value to the project's public Supabase `anon` key (or use `SUPABASE_PUBLISHABLE_KEY` for a `sb_publishable_...` key). This is a public client key, not a password. Never use `service_role` or `sb_secret`.
6. Open the generated `*.layero.app/health` URL. Expected JSON includes `"status":"online"`.
7. Open `*.layero.app/config`. It should return JSON containing `supabaseKey` (the public key). Do not share this response as a secret; the key is intended for public clients.
8. Test `/auth/v1/health` before changing the Android app configuration.

The core Supabase proxy does not require a service-role key. The optional push module does require a dedicated server-only Supabase service-role key; never put it in Android, Web, GitHub source, or chat.

## Important Free-plan limits

Layero's published Free plan includes a monthly runtime-minutes allowance and request/egress limits. Runtime apps sleep when idle and cold-start on a later request. This is not an always-on VPS and cannot guarantee uninterrupted service forever. Check current usage in Layero before production use.

## Supported paths

- `/auth/v1/*`
- `/rest/v1/*`
- `/storage/v1/*`

Supabase Realtime WebSockets are not proxied by this initial version. Search the full Android project for Realtime/WebSocket use before switching production traffic.


## Request throttling

The proxy applies a 60-second in-memory window by default:
- Auth endpoints: 180 requests per source IP.
- REST/PostgREST: 300 requests per bearer-session fingerprint.
- Storage: 60 requests per bearer-session fingerprint.
- Overall safety ceiling: 12,000 requests per source IP.
- TURN credential endpoint: 30 requests per source IP.

The proxy stores only a short SHA-256 fingerprint of the bearer token in memory, never the token itself. IP detection uses the socket peer address and deliberately does not trust caller-supplied forwarding headers. The counters reset when the service restarts or sleeps, so this is application-level abuse throttling, not a distributed DDoS defense. Supabase Auth and database policies remain the authoritative controls.


## UnifiedPush and Web Push (optional until configured)

The API can serve both browser Web Push subscriptions and Android UnifiedPush endpoints through the same Web Push sender.

Generate one VAPID pair once with `npx web-push generate-vapid-keys`. Generate the encryption key as 32 cryptographically random bytes and base64-encode it. Keep both values stable across deployments.

Required private Layero environment variables:
- `NEXCHAT_PUSH_VAPID_PUBLIC_KEY` and `NEXCHAT_PUSH_VAPID_PRIVATE_KEY`: one persistent VAPID key pair.
- `NEXCHAT_PUSH_VAPID_SUBJECT`: a contact URI such as `mailto:security@example.org`.
- `NEXCHAT_PUSH_SERVICE_ROLE_KEY`: Supabase service-role key, server-side only. Never put this in Android, Web, GitHub source, or chat.
- `NEXCHAT_PUSH_ENCRYPTION_KEY`: base64 encoding of exactly 32 random bytes, used for AES-256-GCM encryption of push endpoints and keys at rest.

The `push_subscriptions` table is intentionally inaccessible to `anon` and `authenticated`; only the API's server-side role can access it. Apply migration `0056_push_subscriptions.sql` only after CI/RLS checks and a production rollback review.

Endpoints:
- `GET /push/config`: returns whether push is configured and the public VAPID key.
- `POST /push/register`: authenticated registration with `platform`, `endpoint`, and `keys.p256dh` / `keys.auth`.
- `POST /push/unregister`: authenticated removal by endpoint.
- `POST /push/notify`: authenticated sender submits a just-created `messageId`; the API verifies message ownership, resolves chat members, respects per-chat mute preferences, and sends an encrypted generic sync event (not message text).

The sender uses Web Push encryption (RFC 8291 / `aes128gcm`) and VAPID. Invalid/expired subscriptions are pruned. Endpoints are checked for HTTPS and non-public IP destinations to reduce SSRF risk. Push remains optional; the existing polling path must remain enabled until device/browser delivery tests pass.

## Firebase Cloud Messaging (Android)

Android FCM tokens are registered through the authenticated `/push/fcm/register` endpoint. The API validates the Supabase session, stores only an AES-256-GCM encrypted token plus its SHA-256 lookup hash in `public.fcm_device_tokens`, and revokes the token on logout. The table has RLS enabled and no client-role grants.

For server-side delivery, configure these variables in the private Render environment:

- `FIREBASE_PROJECT_ID=nexchat-4cc38`
- `FIREBASE_SERVICE_ACCOUNT_JSON`: the complete service-account JSON value for this Firebase project. Keep it only in the server's secret environment; never commit it or put it in Android/Web configuration.

The API sends generic notification text only (no message body or personal content). FCM delivery is optional until the server credential is configured. Existing Web Push and UnifiedPush remain supported. Web Firebase Messaging requires a separately registered Firebase Web app and its public web config/VAPID key; those are not part of the Android client config.
