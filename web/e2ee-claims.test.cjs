const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const protectedClientFiles = [
  'web/index.html',
  'docs/index.html',
  'app/src/main/java/ru/nexchat/app/MainActivity.kt',
  'app/src/main/java/ru/nexchat/app/SupabaseChat.kt'
];

// These terms imply a security guarantee, not a roadmap item. Keep them out of
// user-facing client code until protocol, storage, media, device and audit gates
// have all passed. Documentation may discuss E2EE as planned/in development.
const securityClaims = [
  /\be2ee\b/i,
  /end[\s-]*to[\s-]*end[\s-]*encrypt(?:ed|ion)?/i,
  /сквозн\w{0,24}\s+шифр\w{0,24}/i,
  /(?:чат|сообщени\w{0,12})\s+зашифрован\w{0,16}/i,
  /зашифрован\w{0,16}\s+(?:чат|сообщени\w{0,12})/i
];

test('clients do not claim E2EE before the release gates pass', () => {
  for (const file of protectedClientFiles) {
    assert.ok(fs.existsSync(file), 'Missing client source: ' + file);
    const source = fs.readFileSync(file, 'utf8');
    for (const pattern of securityClaims) {
      assert.equal(
        pattern.test(source),
        false,
        file + ' contains an E2EE security claim (' + pattern + '). ' +
          'Do not advertise E2EE until the cross-platform protocol and release gates pass.'
      );
    }
  }
});
