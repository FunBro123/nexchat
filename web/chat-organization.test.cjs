const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const root = path.join(__dirname, "..");
const migration = fs.readFileSync(path.join(root, "supabase", "migrations", "0052_chat_organization.sql"), "utf8");
const api = fs.readFileSync(path.join(root, "app", "src", "main", "java", "ru", "nexchat", "app", "SupabaseChat.kt"), "utf8");
const android = fs.readFileSync(path.join(root, "app", "src", "main", "java", "ru", "nexchat", "app", "MainActivity.kt"), "utf8");
const web = fs.readFileSync(path.join(__dirname, "index.html"), "utf8");
const docs = fs.readFileSync(path.join(root, "docs", "index.html"), "utf8");
test("chat preferences are per-user and restricted by membership RLS", () => {
  assert.match(migration, /alter table public\.chat_preferences enable row level security/i);
  assert.match(migration, /user_id = \(select auth\.uid\(\)\) and public\.is_chat_member\(chat_id\)/i);
  assert.match(migration, /grant update \(is_archived, folder_name\)/i);
});
test("Android loads and saves archive and folder preferences", () => {
  assert.match(api, /fun saveChatOrganization\(/);
  assert.match(api, /chat_preferences\?on_conflict=user_id,chat_id/);
  assert.match(api, /isArchived = preference\?\.first/);
  assert.match(android, /onSetChatOrganization = \{ chat, archived, folder ->/);
  assert.match(android, /selectedFilter == "archive"/);
});
test("Web archive and folders are synced to the current user", () => {
  assert.equal(docs, web);
  assert.match(web, /from\('chat_preferences'\)\.select\('chat_id,is_archived,folder_name(?:,notifications_enabled)?'\)/);
  assert.match(web, /function saveChatOrganization\(/);
  assert.match(web, /id="chat-view-filter"/);
  assert.match(web, /data-chat-action="archive"/);
  assert.match(web, /data-chat-action="folder"/);
});
