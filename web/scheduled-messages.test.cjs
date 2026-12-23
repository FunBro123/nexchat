const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.resolve(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const web = read('web/index.html');
const docs = read('docs/index.html');
const androidChat = read('app/src/main/java/ru/nexchat/app/SupabaseChat.kt');
const androidUi = read('app/src/main/java/ru/nexchat/app/MainActivity.kt');
const androidService = read('app/src/main/java/ru/nexchat/app/NexBackgroundService.kt');
const push = read('layero/nexchat-api/push-service.cjs');
const migration = read('supabase/migrations/0057_silent_messages.sql');

test('Web and GitHub Pages clients expose a quiet-send toggle and persist its flag', () => {
  assert.equal(web, docs, 'Web and Pages clients must remain byte-for-byte synchronized');
  assert.match(web, /id="silent-send"/);
  assert.match(web, /silentSendEnabled=!silentSendEnabled/);
  assert.match(web, /silent:silentSendEnabled/);
  assert.match(web, /Тихая отправка/);
});

test('Android exposes quiet-send control and sends the flag through the authenticated message request', () => {
  assert.match(androidUi, /silentSendEnabled = silentSendEnabled/);
  assert.match(androidUi, /onToggleSilentSend/);
  assert.match(androidUi, /SupabaseChat\.sendMessage\([^\n]*silentSendEnabled\)/);
  assert.match(androidChat, /silent: Boolean = false/);
  assert.match(androidChat, /\.put\("silent", silent\)/);
});

test('Push API and Android polling suppress notifications for silent messages', () => {
  assert.match(push, /select=id,chat_id,sender_id,silent/);
  assert.match(push, /message\.silent === true/);
  assert.match(androidChat, /silent&chat_id=/);
  assert.match(androidService, /if \(message\.silent\) return@forEach/);
});

test('silent is additive, defaults off, and does not change message visibility', () => {
  assert.match(migration, /ADD COLUMN IF NOT EXISTS silent boolean NOT NULL DEFAULT false/i);
  assert.match(migration, /suppress push and local notifications/i);
});

const scheduledMigration = read('supabase/migrations/0058_scheduled_messages.sql');
const scheduledApi = read('layero/nexchat-api/server.js');

test('scheduled message queue is owner-scoped and service-role dispatched atomically', () => {
  assert.ok(scheduledMigration.includes('CREATE TABLE IF NOT EXISTS public.scheduled_messages'));
  assert.ok(scheduledMigration.includes('ENABLE ROW LEVEL SECURITY'));
  assert.ok(scheduledMigration.includes('sender_id = (SELECT auth.uid())'));
  assert.ok(scheduledMigration.includes('FOR UPDATE SKIP LOCKED'));
  assert.ok(scheduledMigration.includes('GRANT EXECUTE ON FUNCTION public.dispatch_due_scheduled_messages(integer) TO service_role'));
  assert.ok(scheduledMigration.includes('reply.chat_id = item.chat_id'));
});

test('scheduled send is available on Android and both synchronized web clients', () => {
  assert.ok(androidChat.includes('fun scheduleMessage('));
  assert.ok(androidChat.includes('fun listScheduledMessages('));
  assert.ok(androidChat.includes('fun cancelScheduledMessage('));
  assert.ok(androidUi.includes('Отложенное сообщение'));
  assert.ok(web.includes('id="scheduled-open"'));
  assert.ok(web.includes('id="schedule-send"'));
  assert.ok(web.includes('async function scheduleDraft()'));
  assert.ok(web.includes("from('scheduled_messages')"));
  assert.equal(web, docs, 'Android companion web clients must remain synchronized');
});

test('scheduled dispatcher endpoint requires a secret and server-side service role key', () => {
  assert.ok(scheduledApi.includes('/internal/scheduled-messages/run'));
  assert.ok(scheduledApi.includes('NEXCHAT_SCHEDULER_SECRET'));
  assert.ok(scheduledApi.includes('SUPABASE_SERVICE_ROLE_KEY'));
  assert.ok(scheduledApi.includes('timingSafeEqual'));
});
