const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const webHtml = fs.readFileSync(path.join(__dirname, 'index.html'), 'utf8');
const docsHtml = fs.readFileSync(path.join(__dirname, '..', 'docs', 'index.html'), 'utf8');
const webCss = fs.readFileSync(path.join(__dirname, 'nexchat-immersive.css'), 'utf8');
const docsCss = fs.readFileSync(path.join(__dirname, '..', 'docs', 'nexchat-immersive.css'), 'utf8');

test('web and Pages entry points and Liquid Glass styles stay synchronized', () => {
  assert.equal(webHtml, docsHtml);
  assert.equal(webCss, docsCss);
  assert.match(webHtml, /<link rel="stylesheet" href="\.\/nexchat-immersive\.css">/);
});

test('design system includes glass surfaces, dark theme and responsive layouts', () => {
  assert.match(webCss, /backdrop-filter:\s*blur\(/);
  assert.match(webCss, /:root\[data-theme="dark"\]/);
  assert.match(webCss, /@media\(max-width:760px\)/);
  assert.match(webCss, /@media\(max-width:900px\)/);
});

test('motion respects reduced-motion preferences and keyboard focus', () => {
  assert.match(webCss, /prefers-reduced-motion:\s*reduce/);
  assert.match(webCss, /:focus-visible/);
});
