const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");

const html = fs.readFileSync(path.join(__dirname, "index.html"), "utf8");
const migration = fs.readFileSync(
  path.join(__dirname, "..", "supabase", "migrations", "0051_message_actions_and_drafts.sql"),
  "utf8"
);

test("message action fields are additive and support reply and forward references", () => {
  assert.match(migration, /ADD COLUMN IF NOT EXISTS edited_at/i);
  assert.match(migration, /ADD COLUMN IF NOT EXISTS reply_to_message_id uuid REFERENCES public\.messages\(id\)/i);
  assert.match(migration, /ADD COLUMN IF NOT EXISTS forwarded_from_message_id uuid REFERENCES public\.messages\(id\)/i);
});

test("message edits are restricted to the sender and recent messages", () => {
  assert.match(migration, /sender_id = \(SELECT auth\.uid\(\)\)/i);
  assert.match(migration, /created_at >= now\(\) - interval '48 hours'/i);
  assert.match(migration, /REVOKE UPDATE ON TABLE public\.messages FROM PUBLIC, anon, authenticated/i);
  assert.match(migration, /GRANT UPDATE \(body\) ON TABLE public\.messages TO authenticated/i);
  assert.match(migration, /NEW\.edited_at := now\(\)/i);
});

test("pins are visible only to chat members and can only be created by the caller", () => {
  assert.match(migration, /CREATE TABLE IF NOT EXISTS public\.chat_pins/i);
  assert.match(migration, /pinned_by = \(SELECT auth\.uid\(\)\)/i);
  assert.match(migration, /public\.is_chat_member\(chat_id\)/i);
});

test("saved messages and drafts are private to the owning account", () => {
  assert.match(migration, /CREATE TABLE IF NOT EXISTS public\.saved_messages/i);
  assert.match(migration, /user_id = \(SELECT auth\.uid\(\)\)/i);
  assert.match(migration, /CREATE TABLE IF NOT EXISTS public\.chat_drafts/i);
  assert.match(migration, /GRANT SELECT, INSERT, UPDATE \(body, updated_at\), DELETE ON public\.chat_drafts TO authenticated/i);
});

test("web chat exposes reply, edit, forward, pin, save and draft actions", () => {
  for (const action of ["reply", "edit", "forward", "pin", "save"]) {
    assert.match(html, new RegExp('data-message-action="' + action + '"'));
  }
  assert.match(html, /reply_to_message_id/);
  assert.match(html, /forwarded_from_message_id/);
  assert.match(html, /saveChatDraft/);
  assert.match(html, /loadChatDraft/);
});

test("reply and forward references cannot cross inaccessible chat boundaries", () => {
  assert.match(migration, /validate_message_action_references/i);
  assert.match(migration, /referenced_chat <> NEW\.chat_id/i);
  assert.match(migration, /public\.is_chat_member\(referenced_chat\)/i);
  assert.match(migration, /BEFORE INSERT OR UPDATE OF reply_to_message_id, forwarded_from_message_id, chat_id/i);
});
