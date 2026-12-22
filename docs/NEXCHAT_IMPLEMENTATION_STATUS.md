# NEXCHAT implementation status

Updated 2026-12-22. This file separates what is merged and deployed from what still needs fresh verification.

## Production and database

- PR #22 added the disposable PostgreSQL/RLS regression gate and is merged into `main`.
- PR #16 (message actions and drafts) is merged into `main`.
- The production Supabase project has migration records for 0051–0054:
  - message actions, reply/forward references, pins, saved messages and drafts;
  - per-user archive/folder preferences;
  - poll validation and votes;
  - per-user message hiding.
- All six feature tables were rechecked after migration and have RLS enabled.
- The disposable PostgreSQL test suite passed for migrations 0051–0054, including cross-user isolation, same-chat reply validation and poll option bounds.
- No existing message rows, accounts or stored attachments were modified by these additive schema migrations.

## Current release candidate

PR #23, **Complete NEXCHAT core parity features across Android and Web**, consolidates the remaining feature work on top of current `main`.

Included in the candidate:
- per-chat message history search;
- attachment filename search;
- chat archive and personal folders;
- single-choice polls and voting;
- per-user bulk message hiding;
- media forwarding support;
- synchronized Android/Web client changes and regression tests.

The web client files `web/index.html` and `docs/index.html` must remain byte-for-byte identical. The quality gate checks this.

## Verified CI/deployment results

- Main-branch full quality gate after PR #16 and the RLS preflight merge: passed.
- Main-branch Android APK build after PR #16: passed.
- Main-branch Web deployment: passed.
- Main-branch public Supabase configuration preparation: passed.
- Consolidated PR #23 must pass a fresh full quality gate and Android PR build on its final head before merge.

## Still required before calling NEXCHAT complete

- Verify PR #23's latest CI and Android APK artifact.
- Test two separate accounts on real Android devices and in Android↔Web combinations.
- Verify message search, archive/folders, polls, hide-for-me, and media forwarding against production data.
- Finish the remaining issue #15 work: scheduled/silent sending, mentions and link previews, group topics/admin log, public channel features, notification delivery/preferences, stickers/GIFs, shared media gallery, contacts/blocking/privacy controls, 2FA/device management, reviewed E2EE design, bots/mini-app isolation, and Android↔Web call/network/audio regression.
- Review notification delivery beyond polling and enable leaked-password protection in Supabase Auth.
- Do not call E2EE, push notifications, or cross-platform calling complete without implementation and end-to-end evidence.
