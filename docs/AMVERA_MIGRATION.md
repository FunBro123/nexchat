# NEXCHAT API: Amvera migration (staging first)

This deployment target is **API only**. Keep the existing web client, Android app, Supabase project, database, Storage, Auth, and current Layero production service unchanged until staging passes all checks.

## Amvera project setup

- Create an application in the Moscow region if available for the account.
- Connect the GitHub repository `FunBro123/nexchat`.
- Set the project source/root directory to `layero/nexchat-api`.
- Deploy branch `infra/amvera-api-migration` first, not `main`.
- The directory contains a Dockerfile and `amvera.yaml`; the app listens on the platform-provided `PORT` (defaults to 3000) and the Amvera container port is configured as 3000.
- Use the generated Amvera hostname for staging. Do not change production DNS or client API URLs during this test.

## Environment variables

Set only in Amvera's private environment-variable settings. Never commit secrets, paste them into chat, or put them in Android/web client configuration.

Required for the Supabase proxy:
- `SUPABASE_ANON_KEY`: public Supabase anon/publishable client key. It is not a service-role key.

Optional TURN configuration (only if already provisioned):
- `NEXCHAT_TURN_URLS`
- `NEXCHAT_TURN_PROVIDER`
- `NEXCHAT_TURN_REST_SECRET` (server-only)
- `NEXCHAT_TURN_USERNAME` and `NEXCHAT_TURN_PASSWORD` (server-only, static-provider alternative)
- `NEXCHAT_TURN_CREDENTIAL_TTL`
- `CLOUDFLARE_TURN_KEY_ID` and `CLOUDFLARE_TURN_KEY_SECRET` (server-only, if using Cloudflare TURN)

Optional push configuration:
- `NEXCHAT_PUSH_VAPID_PUBLIC_KEY`
- `NEXCHAT_PUSH_VAPID_PRIVATE_KEY` (server-only)
- `NEXCHAT_PUSH_VAPID_SUBJECT`
- `NEXCHAT_PUSH_SERVICE_ROLE_KEY` (server-only; use only if approved and required by the existing push design)
- `NEXCHAT_PUSH_ENCRYPTION_KEY` (server-only, stable base64-encoded 32-byte key)
- `FIREBASE_PROJECT_ID` (defaults to `nexchat-4cc38`)
- `FIREBASE_SERVICE_ACCOUNT_JSON` (server-only JSON for the matching Firebase project)

Do not create new keys casually. Existing encrypted push records depend on the same encryption key; changing it can make stored subscriptions/tokens unreadable. Keep existing keys stable when migrating.

## Staging validation checklist

1. `GET /health` returns HTTP 200 and `status: online`.
2. `GET /config` returns HTTP 200 and the expected Supabase project URL; verify the public key is present without sharing it.
3. Test Auth health and a controlled authenticated read using a test account.
4. Verify CORS preflight, REST requests, Storage upload/download, and expected error handling.
5. Verify push configuration reports expected enabled/disabled state. Do not send real notifications until a test device is available.
6. Verify TURN credentials only if TURN secrets are configured; test calls between independent networks before any production switch.
7. Confirm logs contain no secrets and that the service restarts cleanly.
8. Keep Layero production live as rollback until all checks pass.

## Important known limitation

The current API proxy explicitly forwards Supabase Auth, REST, and Storage paths. It does not proxy Supabase Realtime WebSockets. Confirm the clients continue to connect to Realtime directly before switching any production API endpoint.

## Production cutover

Only after staging validation and an approved maintenance window:
- Update the API base URL in the Android and web clients through a reviewed change.
- Preserve the current Supabase project and all database data.
- Deploy and test the clients.
- Keep the old Layero service and hostname available for rollback until the new deployment is stable.

This guide does not authorize deleting the old service, changing DNS, migrating databases, or rotating secrets.
