# NEXCHAT end-to-end encryption architecture

Status: design gate; implementation is NOT enabled.

Last reviewed: 2026-12-23

## Current verified state

- Migration `0017_e2ee_device_key_directory.sql` creates a public device-key directory.
- The directory stores public identity keys and signed prekeys. It does not create sessions, encrypt/decrypt messages, rotate ratchets, encrypt attachments, or verify contacts.
- The current message schema has a plaintext `messages.body` field. Existing Android and Web message paths therefore must be treated as plaintext until each path is migrated and tested.
- Android currently has AndroidX Security and Tink dependencies, but no verified Signal Protocol implementation is wired into the message pipeline.
- The existing device-key directory is a starting point only. Do not display an E2EE lock or claim a chat is encrypted based on the directory row.

## Security goals

1. Only the participating user devices can decrypt message content and attachment bytes.
2. Private identity, signed-prekey, one-time-prekey, session and backup keys never leave the device in plaintext.
3. New devices require an explicit authenticated linking/recovery flow; a server-side account login alone must not silently gain old message history.
4. Message encryption and decryption happen before data reaches Supabase, Render, push providers, logs or analytics.
5. Users can inspect and verify device identities and revoke lost devices.
6. Group membership changes trigger cryptographic membership/key changes; removed members cannot decrypt future messages.
7. Web and Android clients interoperate using one versioned, documented wire format.
8. No custom cryptographic primitives or home-grown ratchet implementation.

## Protocol selection gate

Before implementation, select maintained, audited libraries that support both Android/JVM and browsers and pin exact versions. The implementation review must verify:
- a supported asynchronous authenticated key agreement (Signal X3DH/PQXDH family or a documented successor);
- Double Ratchet message-key evolution and replay/out-of-order handling;
- multi-device session management;
- authenticated device bundles and signed-prekey validation;
- safe browser key storage and Android Keystore-backed key protection;
- group protocol/library support and membership-change semantics;
- licensing, maintenance status, security advisories and reproducible test vectors.

Do not assume that a protocol specification alone is an implementation. Do not implement cryptography using Web Crypto/Tink primitives as a substitute for a reviewed messaging protocol.

### 1:1 chats

Preferred evaluation baseline: a maintained Signal-protocol implementation (asynchronous prekey establishment plus Double Ratchet and multi-device session management). The final choice remains gated on a maintained browser + Android library pair and cross-client test vectors.

### Group chats

Evaluate a maintained MLS (RFC 9420) implementation or another reviewed group protocol with explicit epoch changes and member removal. Do not reuse a 1:1 session key as a group key. A group protocol must prove that a removed member cannot decrypt messages from later epochs.

## Device-key directory requirements

The existing `e2ee_device_keys` table is a public-key directory, not a key vault. Before production use:
- validate public-key encodings and protocol identifiers in the client and server-side validation path;
- bind signed prekeys to the identity key and verify signatures before use;
- add one-time prekey inventory with atomic claim/consume semantics and abuse limits;
- prevent a device from replacing another user's key bundle;
- record key changes so clients can warn about identity changes;
- support device revocation and stop issuing new sessions to revoked devices;
- rate-limit bundle reads and writes without exposing private material;
- test RLS with a user outside the chat, a member, a revoked device and multiple devices.

Never place private keys, recovery secrets or plaintext backups in this table.

## Versioned encrypted-message envelope

The protocol adapter must define a canonical, versioned envelope before changing message persistence. At minimum it must carry:
- envelope/schema version and protocol identifier;
- chat ID and message ID binding;
- sender user ID and sender device ID;
- recipient device/session routing information where required by the protocol;
- ciphertext and authentication data;
- ratchet/prekey or group epoch metadata required by the selected library;
- a bounded attachment manifest whose file contents are encrypted independently.

The envelope must be authenticated as a whole. Reject unknown versions, malformed encodings, oversized payloads, wrong-chat bindings and unauthenticated metadata. Never silently fall back from failed decryption to rendering ciphertext as plaintext.

## Media, search, notifications and integrations

- Encrypt media locally with a fresh random content key; upload ciphertext only. Wrap the content key for authorized recipient devices using the selected protocol.
- Keep filenames, captions, thumbnails, waveform previews and EXIF/location data out of plaintext storage unless the user explicitly chooses otherwise.
- Server-side full-text search cannot index encrypted message bodies. Add local per-device search indexes only after the encrypted message store is stable.
- Push payloads must contain generic notifications, not message text, previews, captions or secret-chat participant content.
- Bots, mini-apps, server-side previews, transcription and moderation cannot read E2EE content. Require an explicit user-mediated export/share or a separate non-E2EE chat mode.
- Forwarding between encrypted chats must decrypt and re-encrypt on the sender device; do not copy ciphertext between unrelated sessions.
- Calls require a separate media-security design and verification of WebRTC transport security. E2EE message status must not imply E2EE calls.

## Rollout plan

1. Protocol/library due diligence and threat model.
2. Cross-platform crypto adapter with published test vectors and no UI toggle.
3. Device enrollment, key verification, revocation and encrypted local key storage.
4. 1:1 Android↔Web session establishment and message round-trip tests.
5. Multi-device, offline delivery, replay, out-of-order, reinstall and recovery tests.
6. Encrypted attachments and generic push notifications.
7. Group protocol, epoch changes, add/remove member tests.
8. Independent cryptographic/security review and staged opt-in rollout.
9. Only after all gates pass: enable E2EE indicators and describe the exact protection and limitations to users.

## Release-blocking tests

- Android sender -> Web receiver and Web sender -> Android receiver.
- Two devices for one account; new device linking and device revocation.
- Offline recipient, delayed delivery, duplicate delivery, out-of-order delivery and replay attempts.
- Tampered ciphertext, invalid signatures, changed identity keys and malformed envelopes fail closed.
- Group member addition/removal and old/new epoch isolation.
- Attachment bytes and metadata remain unreadable from storage and server logs.
- RLS isolation for key bundles and one-time prekeys.
- No plaintext appears in push payloads, crash logs, analytics or server logs.
- Key loss/recovery behavior is explicit and tested; the server cannot reconstruct private keys.

## Release rule

Until the gates above pass, NEXCHAT must label the feature as planned/in development, not end-to-end encrypted. Existing chats remain ordinary server-readable chats. Never silently convert or misrepresent their security state.

## Library compatibility findings (2026-12-23)

The official `signalapp/libsignal` repository exposes Java and TypeScript APIs over Rust, but its README says use outside Signal is unsupported and APIs may change. Its Android build documentation currently specifies JDK 21, while this repository's Android build targets Java 17. The published TypeScript package is a Node native addon; it is not a browser bundle. Therefore it is not a drop-in shared Android + Web dependency.

Consequences:
- Do not add `@signalapp/libsignal-client` to the browser page and assume Web support.
- Do not add the Android artifact until the JDK/toolchain and native ABI compatibility are validated on the project's CI and supported Android devices.
- Investigate a maintained, audited Rust/WASM browser path or a separate reviewed browser implementation with identical protocol test vectors. A wrapper around an unsupported native addon is not sufficient.
- A candidate group implementation such as `mls-rs` advertises MLS support, but browser/WASM packaging, maintenance, security review, storage semantics and Android interoperability still need independent validation before adoption.

The protocol choice remains OPEN until a single cross-platform interoperability plan passes a prototype spike and published test vectors. This avoids shipping two clients that both claim E2EE but cannot decrypt each other's messages.

## Additional cross-platform candidates to evaluate

A browser-capable pure-TypeScript implementation now exists as an independent Signal-Protocol profile (OpenE2EE). Its project documentation advertises browser and Expo support, device-local storage, PQXDH/ratcheting, multi-device sessions, group messaging and attachment encryption. It explicitly states that it is not affiliated with Signal Messenger and is not wire-compatible with Signal/libsignal. These are project claims, not an independent security audit; verify source, release provenance, threat model, test vectors, dependency tree and maintenance before adoption.

This is not yet a direct fit for the current Kotlin/Compose Android client: the documented native adapter targets Expo/React Native, while the browser adapter targets Web. Embedding a TypeScript runtime into the existing Android app would add a new runtime and storage boundary that needs a separate engineering/security review. Do not add the dependency just to obtain a quick green check.

For a shared Rust core, `mls-rs` advertises RFC 9420 support and WASM builds, but it is a group-messaging protocol implementation, not a complete 1:1 Signal session implementation. It may be evaluated for groups only after checking its Android binding, browser persistence, supported cipher suites, interoperability and security review.

Current decision: no cryptographic dependency is approved yet. Run a small isolated interoperability spike (not connected to production chats) before selecting either route.
