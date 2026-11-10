# NEXCHAT API Proxy

A minimal Cloudflare Worker that forwards only NEXCHAT's required Supabase HTTP API paths:
- `/auth/v1/*`
- `/rest/v1/*`
- `/storage/v1/*`

It does not contain a Supabase service-role key and does not bypass Supabase Auth or RLS. The Android app continues to send its public anon/publishable key and the signed-in user's access token.

## Important limitation

Cloudflare Workers are not hosted in Russia. This proxy may provide a different network route to Supabase, but it is **not guaranteed** to be reachable from Russian networks. Test `/health` without VPN before changing the Android app's API base URL.

## Deploy

Deploy `worker.js` as the Worker named `nexchat-api` in the Cloudflare account connected to the project. No secrets or paid resources are required for this basic proxy.

After deployment, verify:
- `GET /health` returns `{"service":"NEXCHAT API","status":"online",...}`
- `GET /auth/v1/health` returns the upstream Supabase response.

Do not point the production app at this proxy until both checks pass from a Russian mobile network without VPN. This proxy covers HTTP Auth, PostgREST, and Storage; it does not proxy Supabase Realtime WebSockets.
