const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const root = path.join(__dirname, "..");
const api = fs.readFileSync(path.join(root, "app", "src", "main", "java", "ru", "nexchat", "app", "SupabaseChat.kt"), "utf8");
const android = fs.readFileSync(path.join(root, "app", "src", "main", "java", "ru", "nexchat", "app", "MainActivity.kt"), "utf8");
const web = fs.readFileSync(path.join(__dirname, "index.html"), "utf8");
const docs = fs.readFileSync(path.join(root, "docs", "index.html"), "utf8");
// The source-chat read policy predates the destination-upload hardening migration.
const mediaStoragePolicy = fs.readFileSync(path.join(root, "supabase", "migrations", "0006_chat_media.sql"), "utf8");
const storagePolicy = fs.readFileSync(path.join(root, "supabase", "migrations", "0048_harden_storage_and_row_updates.sql"), "utf8");

test("Android media forwarding copies into the destination chat and records attribution", () => {
  assert.match(api, /storage\/v1\/object\/copy/);
  assert.match(api, /sourceSegments\.size != 3/);
  assert.match(api, /sourceSegments\[1\] != source\.senderId/);
  assert.match(api, /targetChatId == source\.chatId/);
  assert.match(api, /"sourceKey", source\.attachmentPath/);
  assert.match(api, /"destinationKey", destination/);
  assert.match(api, /\.put\("message_type", source\.messageType\)/);
  assert.match(api, /\.put\("forwarded_from_message_id", source\.id\)/);
  assert.match(android, /SupabaseChat\.forwardMessage\(accessToken, target\.id, currentUserId, source\)/);
});

test("Web media forwarding copies storage objects and cleans up on message insert failure", () => {
  assert.equal(docs, web);
  assert.match(web, /sourceSegments\.length!==3/);
  assert.match(web, /sourceSegments\[1\]!==m\.sender_id/);
  assert.match(web, /client\.storage\.from\('chat-media'\)\.copy\(m\.attachment_path,copiedPath\)/);
  assert.match(web, /forwarded_from_message_id:m\.id/);
  assert.match(web, /client\.storage\.from\('chat-media'\)\.remove\(\[copiedPath\]\)/);
});

test("storage policies require membership in both source and destination chats", () => {
  assert.match(mediaStoragePolicy, /CREATE POLICY "Chat members read media"[\s\S]*?cm\.chat_id::text = \(storage\.foldername\(name\)\)\[1\]/i);
  assert.match(storagePolicy, /CREATE POLICY "Chat members upload own media"[\s\S]*?cm\.chat_id::text = \(storage\.foldername\(objects\.name\)\)\[1\]/i);
  assert.match(storagePolicy, /\(storage\.foldername\(objects\.name\)\)\[2\] = \(SELECT auth\.uid\(\)\)::text/i);
});
