const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const web = fs.readFileSync('web/index.html', 'utf8');
const docs = fs.readFileSync('docs/index.html', 'utf8');
const migration = fs.readFileSync('supabase/migrations/0059_telegram_topics_mentions_hashtags.sql', 'utf8');

test('hosted web clients stay synchronized', () => {
  assert.equal(docs, web);
});

test('group topics are selectable and new messages carry the selected topic', () => {
  assert.match(web, /async function loadTopics\(\)/);
  assert.match(web, /async function createGroupTopic\(\)/);
  assert.match(web, /payload\.topic_id=activeTopicId/);
  assert.match(migration, /create table if not exists public\.group_topics/i);
  assert.match(migration, /messages_topic_same_chat_fk/i);
});

test('Android client can load/create group topics and persist topic-scoped messages', () => {
  const android = fs.readFileSync('app/src/main/java/ru/nexchat/app/SupabaseChat.kt', 'utf8');
  const ui = fs.readFileSync('app/src/main/java/ru/nexchat/app/MainActivity.kt', 'utf8');
  assert.match(android, /fun listGroupTopics\(/);
  assert.match(android, /fun createGroupTopic\(/);
  assert.match(android, /topic_id/);
  assert.match(ui, /Новая тема группы/);
  assert.match(ui, /onSend\(activeTopicId, mentionedMemberIds/);
  assert.match(ui, /notifyMessageMentions\(active\.accessToken, sentMessage\.id, mentionOnly = true\)/);
  assert.match(ui, /notifyMessageMentions\(active\.accessToken, sentMessage\.id, mentionOnly = false\)/);
});

test('Android exposes indexed hashtag search in the chat search field', () => {
  const android = fs.readFileSync('app/src/main/java/ru/nexchat/app/SupabaseChat.kt', 'utf8');
  const ui = fs.readFileSync('app/src/main/java/ru/nexchat/app/MainActivity.kt', 'utf8');
  assert.match(android, /fun searchHashtag\(/);
  assert.match(android, /message_hashtags\?select=message_id/);
  assert.match(ui, /Поиск по сообщениям или #хештегу/);
  assert.match(ui, /SupabaseChat\.searchHashtag/);
});

test('mentions are resolved only against members of the active chat', () => {
  assert.match(web, /function mentionedMemberIds\(body\)/);
  assert.match(web, /allowed\.has\(p\.id\)/);
  assert.match(web, /from\('message_mentions'\)\.insert/);
  assert.match(migration, /message_mentions_select_chat_members/i);
  assert.match(migration, /message_mentions_insert_sender/i);
  assert.match(migration, /m\\.chat_id = message_mentions\\.chat_id/i);
});

test('hashtags are indexed server-side and searchable only within the active chat', () => {
  assert.match(web, /function searchHashtag\(tag\)/);
  assert.match(web, /from\('message_hashtags'\).*eq\('chat_id',activeChat\.id\).*eq\('tag',tag\)/);
  assert.match(web, /data-hashtag/);
  assert.match(migration, /create table if not exists public\.message_hashtags/i);
  assert.match(migration, /create trigger messages_index_hashtags/i);
  assert.match(migration, /message_hashtags_select_members/i);
});
