const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");

const html = fs.readFileSync(path.join(__dirname, "index.html"), "utf8");
const migration = fs.readFileSync(
  path.join(__dirname, "..", "supabase", "migrations", "0046_atomic_story_publication.sql"),
  "utf8"
);
const hardeningMigration = fs.readFileSync(
  path.join(__dirname, "..", "supabase", "migrations", "0047_harden_story_audience_rpc.sql"),
  "utf8"
);

test("web story publication sends story and audience through one database RPC", () => {
  const start = html.indexOf("$('story-publish').onclick=async()=>{");
  const end = html.indexOf("\nasync function storyOpenOwner", start);
  assert.notEqual(start, -1, "story publish handler exists");
  assert.notEqual(end, -1, "story publish handler has a clear end");
  const handler = html.slice(start, end);
  assert.match(handler, /client\.rpc\('create_story_with_audience'/);
  assert.doesNotMatch(handler, /from\('stories'\)\.insert/);
  assert.doesNotMatch(handler, /from\('story_audience_users'\)\.insert/);
  assert.match(handler, /story-media'\)\.remove\(\[path\]\)/);
});

test("atomic story RPC validates the caller and runs with caller privileges", () => {
  assert.match(migration, /SECURITY INVOKER/i);
  assert.match(migration, /auth\.uid\(\)/);
  assert.match(migration, /REVOKE ALL ON FUNCTION[\s\S]*FROM PUBLIC, anon/i);
  assert.match(migration, /GRANT EXECUTE ON FUNCTION[\s\S]*TO authenticated/i);
  assert.match(migration, /INSERT INTO public\.stories/i);
  assert.match(migration, /INSERT INTO public\.story_audience_users/i);
});

test("story audience hardening blocks direct contacts-except inserts", () => {
  assert.match(hardeningMigration, /SECURITY DEFINER/i);
  assert.match(hardeningMigration, /auth\\.uid\\(\\)/);
  assert.match(hardeningMigration, /DROP POLICY IF EXISTS stories_insert_own/i);
  assert.match(hardeningMigration, /audience <> 'contacts_except'/i);
  assert.match(hardeningMigration, /REVOKE ALL ON FUNCTION[\\s\\S]*FROM PUBLIC, anon/i);
  assert.match(hardeningMigration, /GRANT EXECUTE ON FUNCTION[\\s\\S]*TO authenticated/i);
});
