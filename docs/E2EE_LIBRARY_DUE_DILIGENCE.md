# NEXCHAT E2EE library due diligence

Status: evaluation only — no cryptographic dependency approved.
Reviewed: 2026-12-23
Baseline: `main` at `1355e2668fa53f830ea1da40b1c6e2e521e9c279`.

## Executive decision

Do not integrate a candidate library into production yet. The best current cross-runtime lead is the independent OpenE2EE pure-TypeScript Signal-profile SDK because it documents browser and React Native runtimes. It is not a drop-in solution for NEXCHAT's native Kotlin/Compose Android app, it is not wire-compatible with Signal Messenger or libsignal, and its own threat model says it has not received an independent third-party security audit.

This candidate may enter an isolated, non-production interoperability spike only after its exact source revision, release provenance, dependency tree, protocol deviations, test vectors, and storage adapters are reviewed. No real user messages, keys, or production Supabase tables may be used in that spike.

## NEXCHAT compatibility constraints

Verified in the current repository:

- Android is a native Kotlin/Compose application, not React Native or Expo.
- Android source/target compatibility and Kotlin JVM target are 17.
- The web client is a standalone browser application and currently ships inline JavaScript.
- Current message paths persist and render plaintext `messages.body`.
- Existing `e2ee_device_keys` is only a public-key directory; it does not provide sessions, ratchets, encryption, or device verification.
- No E2EE dependency is currently wired into the message pipeline.

Any candidate must therefore provide a supported native Android integration and browser integration that produce interoperable envelopes and identical protocol state transitions. A JavaScript runtime embedded into Android, a WebView bridge, or two unrelated implementations is not accepted without a separate threat-model and interoperability review.

## Candidate assessment

### OpenE2EE Signal Protocol SDK — promising, not approved

Documented strengths:

- Pure TypeScript package with documented browser and React Native/Expo runtimes.
- Documents PQXDH, Double Ratchet, multi-device support, groups, encrypted attachments, and safety-number verification.
- Documents local storage adapters and a self-hosted delivery adapter.
- Published under MIT or Apache-2.0 according to its project documentation.

Blocking limitations and risks:

- The documented native mobile adapter is React Native/Expo. NEXCHAT is Kotlin/Compose; no supported Kotlin/JVM adapter has been established.
- It is an independent Signal-protocol profile, not affiliated with Signal and not wire-compatible with Signal Messenger or libsignal.
- Its own threat model explicitly states that no independent security-firm audit has been performed.
- Its browser documentation explicitly states that origin-delivered JavaScript can access stored protocol state and invoke key operations; XSS or a compromised deployment can capture plaintext before encryption.
- The browser store requires a strict CSP and a WebAssembly worker policy. NEXCHAT's current standalone inline-script architecture must be reviewed and likely reworked before integration.
- The SDK documents metadata that remains visible to a relay, including routing identifiers, timing, envelope sizes, device counts and group sizes.
- Its documented deviations from protocol specifications and post-quantum profile require line-by-line review before any adoption.

Decision: keep as an isolated research candidate only. Do not add it to Android or Web production dependencies.

### Signal libsignal — not a shared drop-in dependency

- The upstream project exposes Java and TypeScript APIs over Rust.
- The upstream README states that use outside Signal is unsupported and APIs/bridge layers may change.
- Its Android build documentation currently specifies JDK 21, while NEXCHAT currently targets Java 17.
- The TypeScript package is not established as a browser-native bundle for this client.

Decision: do not wire it into the current app until Android toolchain compatibility, browser runtime support, licensing, release stability, and cross-client vectors are independently demonstrated.

### MLS implementations — group protocol research only

MLS (RFC 9420) is relevant to group messaging and membership epochs, but it does not replace the 1:1 asynchronous session protocol. A Rust MLS library advertising WASM support is not, by itself, a complete Android + browser messaging stack. Browser crypto provider maturity, Android bindings, persistent state, and independent security review remain open.

Decision: evaluate separately for group chats after a 1:1 protocol path is proven. Do not reuse 1:1 session keys as group keys.

## Required isolated spike

The spike must not connect to production Supabase, Render, push, or real user accounts.

1. Pin exact candidate versions and source commits; archive package lockfiles and checksums.
2. Build two independent test participants with disposable identities and storage.
3. Prove a complete round trip in both directions: browser -> Android and Android -> browser.
4. Verify first-contact prekey setup, signed-prekey validation, session persistence/restart, out-of-order delivery, duplicate delivery, replay rejection, and tamper rejection.
5. Verify two devices for one account and explicit device revocation behavior.
6. Verify that a revoked or removed group member cannot decrypt later group epochs before evaluating group support.
7. Inspect storage and transport captures to prove that only public key material and ciphertext leave each device.
8. Test browser XSS/CSP assumptions and Android Keystore integration; document residual risks in user-facing terms.
9. Run published vectors plus project-specific cross-runtime vectors. A green build alone is not cryptographic evidence.
10. Obtain an independent cryptographic review before any production rollout.

## Production integration gates

All of the following remain mandatory:

- Versioned authenticated message envelope bound to chat, sender device, recipient/session and protocol version.
- Private identity/session keys protected by Android Keystore and browser-specific storage controls; no private key sent to Supabase.
- Device enrollment, identity-change warnings, safety-number verification, revocation and multi-device policy.
- Encrypted attachment bytes and metadata before upload.
- Generic push notifications with no plaintext message content.
- Local search only for encrypted message bodies.
- No plaintext in API logs, analytics, crash reports, server jobs or database rows.
- Group membership changes rotate cryptographic state; removed members cannot read future epochs.
- Explicit recovery and backup policy that does not give the server plaintext keys.
- Independent security review and staged opt-in migration. Existing plaintext chats must never be silently represented as E2EE.

## Current decision

No dependency is approved. OpenE2EE is the strongest documented browser + TypeScript lead found in this review, but its Kotlin/Compose integration and independent audit status are release blockers. Continue research and an isolated compatibility spike; do not change production chat storage or display an E2EE badge yet.
