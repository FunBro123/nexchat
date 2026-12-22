const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const root = path.join(__dirname, "..");
const migration = fs.readFileSync(path.join(root, "supabase", "migrations", "0054_message_hidden_for_users.sql"), "utf8");
const api = fs.readFileSync(path.join(root, "app", "src", "main", "java", "ru", "nexchat", "app", "SupabaseChat.kt"), "utf8");
const android = fs.readFileSync(path.join(root, "app", "src", "main", "java", "ru", "nexchat", "app", "MainActivity.kt"), "utf8");
const web = fs.readFileSync(path.join(__dirname, "index.html"), "utf8");
const docs = fs.readFileSync(path.join(root, "docs", "index.html"), "utf8");
test("message hiding is per-user and does not delete shared messages", () => {
  assert.match(migration, /PRIMARY KEY \(user_id, message_id\)/i);
  assert.match(migration, /user_id = \(SELECT auth\.uid\(\)\)/i);
  assert.match(migration, /public\.is_chat_member\(m\.chat_id\)/i);
  assert.match(migration, /REVOKE ALL ON TABLE public\.message_hidden_for_users FROM PUBLIC, anon/i);
  assert.doesNotMatch(migration, /DELETE FROM public\.messages/i);
});
test("Android supports bulk hide and filters hidden messages from history and search", () => {
  assert.match(api, /fun hideMessagesForMe\(/);
  assert.match(api, /message_hidden_for_users\?select=message_id/);
  assert.match(api, /filterNot \{ it\.id in hiddenIds \}/);
  assert.match(android, /selectedMessageIds/);
  assert.match(android, /SupabaseChat\.hideMessagesForMe\(/);
  assert.match(android, /Скрыть у меня/);
});
test("Web and GitHub Pages support multi-select and personal hiding", () => {
  assert.equal(docs, web);
  assert.match(web, /message-selection-bar/);
  assert.match(web, /function toggleMessageSelection\(/);
  assert.match(web, /function hideSelectedMessages\(/);
  assert.match(web, /message_hidden_for_users/);
  assert.match(web, /data-message-action="select"/);
});
