const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");

for (const file of ["index.html", "../docs/index.html"]) {
  const html = fs.readFileSync(path.join(__dirname, file), "utf8");
  test("reaction values are escaped before entering HTML in " + file, () => {
    const start = html.indexOf("async function loadMessageReactions");
    const end = html.indexOf("async function toggleReaction", start);
    assert.notEqual(start, -1, "reaction renderer exists");
    assert.notEqual(end, -1, "reaction renderer has a clear end");
    const renderer = html.slice(start, end);
    assert.match(renderer, /data-emoji="\x27\+escapeHtml\(emoji\)\+\x27"/);
    assert.match(renderer, />\x27\+escapeHtml\(emoji\)\+\x27 /);
    assert.doesNotMatch(renderer, /data-emoji="\x27\+emoji\+\x27"/);
  });
}
