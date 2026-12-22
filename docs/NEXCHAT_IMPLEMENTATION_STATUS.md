# NEXCHAT implementation status

This document tracks the cross-platform feature packets currently prepared for review. It does not imply that any database migration has been applied or that a production release has been deployed.

## Prepared pull requests

| PR | Scope | Current status |
|---|---|---|
| #16 | Message replies, editing, text forwarding, pins, saved messages, drafts, Android action menu | Ready for review; quality gate and Android build passed |
| #17 | Search message text in the current chat (Android + Web) | Ready for review; quality gate and Android build passed |
| #18 | Search attachment filenames (Android + Web) | Ready for review; quality gate and Android build passed |
| #19 | Per-user chat archive and folders (Android + Web) | Ready for review; quality gate and Android build passed |
| #20 | Single-choice polls and media forwarding (Android + Web) | Ready for review; rebase and storage-path validation added; latest CI must pass before merge |

The PRs are stacked in dependency order. Merge only after each base PR is reviewed and merged, then re-check the next PR against the updated base.

## Release gates

- Run the full web, API, migration, and Android CI checks on the latest head commit.
- Review all RLS policies, grants, Storage copy permissions, and migration rollback behavior.
- Do not apply migrations to production until the review and security checks pass.
- Do not deploy web configuration while the Layero API health/config/Auth checks fail.
- Verify Android and Web behavior with real accounts and files before calling the features complete.
- Keep `web/index.html` and `docs/index.html` identical.

## Still outstanding from issue #15

Scheduled delivery, dependable push notifications and incoming-call notifications, notification preferences, multiple-message selection, silent sending, mentions, hashtag/link previews, group topics and admin logs, public channel subscriptions/comments/statistics, sticker/GIF packs, shared media gallery, contact blocking/privacy controls, two-step verification, E2EE design/review, bots and mini-app sandboxing, and cross-platform call/network/audio regression remain separate implementation and verification work.

Some items depend on server-side scheduling, FCM credentials, or the Layero API becoming healthy. They must not be represented as completed by client-only UI.
