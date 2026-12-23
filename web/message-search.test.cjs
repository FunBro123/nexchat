const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");

const root = path.join(__dirname, "..");
const web = fs.readFileSync(path.join(__dirname, "index.html"), "utf8");
const docs = fs.readFileSync(path.join(root, "docs", "index.html"), "utf8");
const androidUi = fs.readFileSync(path.join(root, "app", "src", "main", "java", "ru", "nexchat", "app", "MainActivity.kt"), "utf8");
const androidApi = fs.readFileSync(path.join(root, "app", "src", "main", "java", "ru", "nexchat", "app", "SupabaseChat.kt"), "utf8");

test("web and GitHub Pages clients include the same message search interface", () => {
  assert.equal(docs, web, "docs/index.html must remain synchronized with web/index.html");
  for (const token of ["message-search-toggle", "message-search-input", "message-search-run", "runMessageSearch"]) {
    assert.ok(web.includes(token), "missing web search feature token: " + token);
  }
  assert.match(web, /\.eq\('chat_id',activeChat\.id\)\.ilike\('body',pattern\)/);
  assert.match(web, /\.ilike\('attachment_name',pattern\)/);
  assert.match(web, /\.limit\(100\)/);
});

test("Android exposes authenticated per-chat message and attachment search", () => {
  assert.match(androidApi, /fun searchMessages\(accessToken: String, chatId: String, query: String\)/);
  assert.match(androidApi, /chat_id=eq\.\$id/);
  assert.match(androidApi, /attachment_name=\$fileFilter/);
  assert.match(androidUi, /SupabaseChat\.searchMessages\(accessToken, chat\.id, query\)/);
  assert.match(androidUi, /SupabaseChat\.searchHashtag\(accessToken, chat\.id, query\)/);
  assert.match(androidUi, /items\(displayedMessages, key = \{ it\.id \}\)/);
  assert.match(androidUi, /Поиск по сообщениям/);
});
