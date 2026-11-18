# NEXCHAT API proxy for Layero

This folder contains a Node.js proxy intended for deployment on Layero's permanent Free plan.

## What it does

- Exposes `/health` for a simple health check.
- Proxies only Supabase Auth, REST/PostgREST, and Storage paths.
- Uses a fixed Supabase origin; it is not an arbitrary open proxy.
- Forwards the app's public anon key and the signed-in user's bearer token.
- Does not contain a service-role key and does not bypass Supabase RLS.
- Streams request and response bodies so Storage uploads are not intentionally buffered in memory.

## Deploy

1. Sign in at https://app.layero.ru/ and create a project from the GitHub repository `FunBro123/nexchat`.
2. Set the project root/directory to `layero/nexchat-api`.
3. Select the Free plan and ensure no paid add-ons or overage billing are enabled.
4. Deploy the project.
5. In the Layero service settings, add an environment variable named `SUPABASE_ANON_KEY` and set its value to the project's public Supabase `anon` key (or use `SUPABASE_PUBLISHABLE_KEY` for a `sb_publishable_...` key). This is a public client key, not a password. Never use `service_role` or `sb_secret`.
6. Open the generated `*.layero.app/health` URL. Expected JSON includes `"status":"online"`.
7. Open `*.layero.app/config`. It should return JSON containing `supabaseKey` (the public key). Do not share this response as a secret; the key is intended for public clients.
8. Test `/auth/v1/health` before changing the Android app configuration.

No secrets are required by this proxy. Do not add a Supabase service-role key.

## Important Free-plan limits

Layero's published Free plan includes a monthly runtime-minutes allowance and request/egress limits. Runtime apps sleep when idle and cold-start on a later request. This is not an always-on VPS and cannot guarantee uninterrupted service forever. Check current usage in Layero before production use.

## Supported paths

- `/auth/v1/*`
- `/rest/v1/*`
- `/storage/v1/*`

Supabase Realtime WebSockets are not proxied by this initial version. Search the full Android project for Realtime/WebSocket use before switching production traffic.
