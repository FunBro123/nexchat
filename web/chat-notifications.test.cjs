const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.resolve(__dirname, '..');
const web = fs.readFileSync(path.join(root, 'web/index.html'), 'utf8');
const androidChat = fs.readFileSync(path.join(root, 'app/src/main/java/ru/nexchat/app/SupabaseChat.kt'), 'utf8');
const androidService = fs.readFileSync(path.join(root, 'app/src/main/java/ru/nexchat/app/NexBackgroundService.kt'), 'utf8');
const migration = fs.readFileSync(path.join(root, 'supabase/migrations/0055_chat_notification_preferences.sql'), 'utf8');

test('per-chat notification preference is loaded and defaults to enabled', () => {
  assert.ok(web.includes("from('chat_preferences').select('chat_id,is_archived,folder_name,notifications_enabled')"));
  assert.match(web, /notifications_enabled:p\?\.notifications_enabled!==false/);
  assert.match(web, /if\(preferencesError&&\/notifications_enabled\|column\/i\.test/);
  assert.match(androidChat, /notificationsEnabled: Boolean = true/);
  assert.match(androidChat, /notifications_enabled/);
});

test('Web exposes an accessible per-chat notification toggle and persists it', () => {
  assert.match(web, /data-chat-action="notifications"/);
  assert.match(web, /notifications_enabled:!chat\.notifications_enabled/);
  assert.match(web, /notifications_enabled:payload\.notifications_enabled/);
  assert.doesNotMatch(web, /\$\{c\.notifications_enabled/);
});

test('Android background message notifications respect the user preference', () => {
  assert.match(androidService, /if \(!chat\.notificationsEnabled\) return@forEach/);
  assert.match(androidChat, /fun saveChatNotifications\(/);
});

test('migration grants only the notification preference column in addition to existing settings', () => {
  assert.match(migration, /ADD COLUMN IF NOT EXISTS notifications_enabled boolean NOT NULL DEFAULT true/i);
  assert.match(migration, /GRANT UPDATE \(is_archived, folder_name, notifications_enabled\)/i);
});
