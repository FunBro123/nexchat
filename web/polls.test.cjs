const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const root = path.join(__dirname, "..");
const migration = fs.readFileSync(path.join(root, "supabase", "migrations", "0053_polls.sql"), "utf8");
const api = fs.readFileSync(path.join(root, "app", "src", "main", "java", "ru", "nexchat", "app", "SupabaseChat.kt"), "utf8");
const android = fs.readFileSync(path.join(root, "app", "src", "main", "java", "ru", "nexchat", "app", "MainActivity.kt"), "utf8");
const web = fs.readFileSync(path.join(__dirname, "index.html"), "utf8");
const docs = fs.readFileSync(path.join(root, "docs", "index.html"), "utf8");

test("poll schema validates poll payloads and restricts votes to chat members", () => {
  assert.match(migration, /message_type in \('text','image','video','file','audio','poll'\)/);
  assert.match(migration, /create table if not exists public\.poll_votes/i);
  assert.match(migration, /primary key \(poll_message_id, user_id\)/i);
  assert.match(migration, /alter table public\.poll_votes enable row level security/i);
  assert.match(migration, /public\.is_chat_member\(m\.chat_id\)/i);
  assert.match(migration, /jsonb_array_length\(\(m\.body::jsonb\)->'options'\)/i);
});

test("Android creates polls, votes once per member and renders live totals", () => {
  assert.match(api, /fun createPoll\(/);
  assert.match(api, /fun loadPollVotes\(/);
  assert.match(api, /fun castPollVote\(/);
  assert.match(android, /PollMessageBubble\(/);
  assert.match(android, /SupabaseChat\.createPoll\(/);
  assert.match(android, /SupabaseChat\.castPollVote\(/);
  assert.match(android, /showPollDialog/);
});

test("Web and GitHub Pages clients create and vote in polls", () => {
  assert.equal(docs, web);
  assert.match(web, /id="poll-create"/);
  assert.match(web, /async function createPoll\(/);
  assert.match(web, /function renderPollMarkup\(/);
  assert.match(web, /async function castPollVote\(/);
  assert.match(web, /data-poll-option/);
});
