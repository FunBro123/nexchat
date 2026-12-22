const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

test('web password recovery UI and Supabase flow are present and synchronized', () => {
  const web = fs.readFileSync('web/index.html', 'utf8');
  const pages = fs.readFileSync('docs/index.html', 'utf8');
  assert.equal(pages, web, 'GitHub Pages mirror must match the web client');
  for (const token of [
    'auth-forgot',
    'auth-reset-request-form',
    'auth-new-password-form',
    'resetPasswordForEmail(email,{redirectTo})',
    "event==='PASSWORD_RECOVERY'",
    'client.auth.updateUser({password})',
    'mode=reset-password'
  ]) assert.ok(web.includes(token), 'Missing password recovery integration: ' + token);
});

test('Android can request recovery through the existing Layero/Supabase Auth proxy', () => {
  const auth = fs.readFileSync('app/src/main/java/ru/nexchat/app/SupabaseAuth.kt', 'utf8');
  const activity = fs.readFileSync('app/src/main/java/ru/nexchat/app/MainActivity.kt', 'utf8');
  assert.match(auth, /fun recoverPassword\(email: String, redirectTo: String\)/);
  assert.match(auth, /\/auth\/v1\/recover\?redirect_to=/);
  assert.match(auth, /allowEmptySuccess: Boolean = false/);
  assert.match(auth, /allowEmptySuccess = true/);
  assert.match(auth, /json == null && !allowEmptySuccess/);
  assert.match(activity, /SupabaseAuth\.recoverPassword\(/);
  assert.match(activity, /Забыли пароль\?/);
});
