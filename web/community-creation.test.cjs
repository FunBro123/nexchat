const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");

const web = fs.readFileSync(path.join(__dirname, "index.html"), "utf8");
const android = fs.readFileSync(
  path.join(__dirname, "..", "app", "src", "main", "java", "ru", "nexchat", "app", "SupabaseChat.kt"),
  "utf8"
);
const migration = fs.readFileSync(
  path.join(__dirname, "..", "supabase", "migrations", "0060_atomic_community_creation.sql"),
  "utf8"
);

test("web community creation uses the atomic RPC rather than separate inserts", () => {
  const start = web.indexOf("async function communityCreate(){");
  const end = web.indexOf("\nasync function communityJoin(", start);
  assert.notEqual(start, -1, "community creation handler exists");
  assert.notEqual(end, -1, "community creation handler has a clear end");
  const handler = web.slice(start, end);
  assert.match(handler, /client\.rpc\('create_community'/);
  assert.doesNotMatch(handler, /from\('communities'\)\.insert/);
  assert.doesNotMatch(handler, /from\('community_members'\)\.insert/);
  assert.doesNotMatch(handler, /from\('community_channels'\)\.insert/);
  assert.match(handler, /description\.length>500/);
});

test("Android community creation calls the same RPC and validates the returned UUID", () => {
  const start = android.indexOf("fun createCommunity(");
  const end = android.indexOf("\n    }", start);
  assert.notEqual(start, -1, "Android community creation method exists");
  const method = android.slice(start, end);
  assert.match(method, /\/rest\/v1\/rpc\/create_community/);
  assert.match(method, /p_name/);
  assert.match(method, /p_description/);
  assert.match(method, /p_visibility/);
  assert.doesNotMatch(method, /\/rest\/v1\/communities/);
});

test("atomic community RPC requires the authenticated owner and creates all three records", () => {
  assert.match(migration, /SECURITY INVOKER/i);
  assert.match(migration, /SET search_path\s*=\s*''/i);
  assert.match(migration, /auth\.uid\(\)/);
  assert.match(migration, /INSERT INTO public\.communities/i);
  assert.match(migration, /INSERT INTO public\.community_members/i);
  assert.match(migration, /INSERT INTO public\.community_channels/i);
  assert.match(migration, /REVOKE ALL ON FUNCTION[\s\S]*FROM PUBLIC, anon/i);
  assert.match(migration, /GRANT EXECUTE ON FUNCTION[\s\S]*TO authenticated/i);
  assert.match(migration, /char_length\(v_name\) < 2 OR char_length\(v_name\) > 60/i);
  assert.match(migration, /char_length\(v_description\) > 500/i);
});
