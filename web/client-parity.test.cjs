const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const read = (path) => fs.readFileSync(path, 'utf8');

test('published web source and docs mirror stay byte-for-byte identical', () => {
  assert.equal(read('docs/index.html'), read('web/index.html'));
});

test('Web stories expose a per-story audience selector', () => {
  const web = read('web/index.html');
  assert.match(web, /story-create/);
  assert.match(web, /audience/);
  assert.match(web, /storyPeopleMarkup/);
  assert.match(web, /story_close_friends/);
});

test('Android stories expose a per-story audience selector', () => {
  const android = read('app/src/main/java/ru/nexchat/app/MainActivity.kt');
  assert.match(android, /onPublish\s*=\s*\{\s*uri,\s*audience,/);
  assert.match(android, /Кто увидит:/);
  assert.match(android, /close_friends/);
});
