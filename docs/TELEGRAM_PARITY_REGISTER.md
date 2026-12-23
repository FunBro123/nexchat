# NEXCHAT Telegram-style feature parity register

Updated: 2026-12-23

This is a release register, not a claim that every item is already complete. NEXCHAT remains free to use; Telegram Gifts are intentionally out of scope.

## Current repository baseline

The merged `main` branch contains the core Android/Web clients, Supabase schema through migration 0057, stories, polls, message actions, chat organization, push-subscription foundations, silent messages, calls and Liquid Glass styling.

The following draft pull requests are not production releases:
- PR #29 — scheduled-message backend and clients. Draft; scheduler infrastructure and runtime Android↔Web delivery checks remain required. **Release blocker:** migration `0058_scheduled_messages.sql` stores `body` in plaintext and server dispatch copies it into `messages.body`; this is incompatible with E2EE chats. Before merge, scheduled E2EE messages must be encrypted on the sender device and the queue must store only an authenticated ciphertext envelope (or scheduled send must remain local-only until that is supported).
- PR #31 — Android hide-for-me/delete-for-everyone UI. Draft; two-account device testing remains required.
- PR #32 — group topics, mentions, hashtag search and quiet-send integration. Draft; latest visual commit needs fresh CI/APK validation and runtime E2E.

Do not merge these solely because CI passed. Verify the feature in a staging environment and run the relevant real-device/two-account tests.

### Exact CI snapshot checked 2026-12-23
- PR #34 current head `3474e284e9fabfcebb8ed768505b3666824b640a`: the latest `NEXCHAT full quality gate` completed successfully. This is a repository/CI check only; it does not implement or validate end-to-end encryption. The preceding head `e23b6d87bd2ffd71c9f6b4d02ad80893cbc4b693` had 4/4 checks pass.
- PR #32 head `d6d23422e884d91fac60d28e553105d155c2ae94`: Web, API, disposable PostgreSQL/RLS, migration validation, Android assemble and syntax checks passed on the recorded snapshot. This is not a real-device acceptance test; confirm the latest branch head and checks before merge.
- PR #31 head `90800b3af774cf849de83c7b76bbc6f5fa58bdc0`: Android assemble passed; the full Web/API/RLS suite and two-account device test are not evidenced here.
- PR #29 head `a2836d198d03cd79dfa14b2108ed066606a80e8f`: Web, API, disposable PostgreSQL/RLS, migration validation, Android assemble and syntax checks passed. Render scheduler configuration and runtime delivery/cancellation tests remain outstanding.

## Feature register

| Area | Capability | Release evidence still required |
|---|---|---|
| Messaging | Text, replies, edits, delete-for-me, delete-for-everyone, forwarding, pins, drafts | Android/Web parity, authorization and two-account tests |
| Organization | Archive, folders, saved messages, chat mute and notification preferences | Cross-client sync and RLS isolation |
| Search | Chat history, attachment names, hashtags | Correct pagination, permissions and encrypted-chat local search design |
| Groups | Roles, admin controls, invite links, topics, mentions, hashtags | Member/non-member authorization and notification tests |
| Channels/communities | Public/private discovery, subscriber management, moderation and posting rights | Public/private RLS, abuse controls and admin audit |
| Stories | Audience selector, views, privacy exclusions, media | Author-selected audience and non-member access tests |
| Media | Images, files, audio, video, galleries, video notes, voice notes | Upload limits, playback, storage policies and Android↔Web round trips |
| Calls | 1:1 and group audio/video, device audio routes, TURN fallback | Mobile-data/Wi-Fi, Bluetooth, reconnect and real-device tests |
| Notifications | Push, mentions, silent delivery, per-chat preferences | Real push delivery and privacy-safe payload inspection |
| Account security | 2FA, active sessions, device list, login alerts, blocking/privacy controls | Recovery and account-takeover threat tests |
| E2EE | 1:1, multi-device, encrypted media, verified identities, group encryption | See `E2EE_ARCHITECTURE.md`; no release claim before all gates pass |
| Extensibility | Bots, mini-apps, stickers/GIFs, link previews | Permission isolation, safe rendering and abuse protections |
| Accessibility | Keyboard navigation, screen readers, reduced motion, responsive layouts | Automated and manual accessibility checks |

## Unified release scope

The single Android + Web release must cover the full user-facing set: messaging actions; groups, channels, roles, topics, mentions and hashtags; stories with author-selected audience; voice/video messages and media; 1:1/group audio-video calls; scheduled and silent messages; search, folders, archive and saved messages; notifications; device/session/privacy/account security controls; real 1:1 and group E2EE; and a consistent responsive Liquid Glass design system. A capability is release-ready only when its Android and Web paths, authorization, failure states, accessibility and cross-client synchronization have been verified. No feature is considered complete from UI presence alone.

## Required release pipeline

1. Every database change must include RLS tests using separate users and a disposable PostgreSQL/Supabase environment.
2. Every user-facing feature must be implemented in Android and Web or explicitly marked platform-limited.
3. Web deployment source files `web/index.html` and `docs/index.html` must remain synchronized where the quality gate requires it.
4. Run the full Web/API/SQL quality gate and Android build against the exact release commit.
5. Run staging E2E with at least two accounts, including an unauthorized user.
6. Verify Render deploy status before calling the web release live.
7. Verify APK installation and core flows on a real Android device before recommending installation.
8. Keep unfinished work in draft PRs; do not merge or deploy security-sensitive changes without evidence.

## Security and privacy defaults

- No secret/service-role credentials in Android or browser bundles.
- RLS is mandatory for every exposed user-data table and Storage object.
- Push notifications never contain private message content for E2EE chats.
- User-visible E2EE indicators must reflect the actual cryptographic state, not a preference flag.
- Avoid server-side plaintext processing in E2EE chats.
