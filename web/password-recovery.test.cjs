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
    'signup-captcha-wrap',
    'signup-captcha',
    'client.auth.signUp({email,password,options:{captchaToken:token}})',
    'function ensureSignupCaptcha()',
    'function resetSignupCaptcha()',
    'auth-new-password-form',
    'resetPasswordForEmail(email,{redirectTo,captchaToken:token})',
    'https://js.hcaptcha.com/1/api.js?render=explicit',
    "sitekey:'9df891ba-dd70-4a12-8e6a-200adc7cd644'",
    'window.hcaptcha.render',
    'window.hcaptcha.reset',
    'Пройди проверку безопасности, чтобы создать аккаунт',
    'Пройди проверку безопасности',
    "event==='PASSWORD_RECOVERY'",
    'client.auth.updateUser({password})',
    'mode=reset-password',
    "params.get('mode')==='request-reset'",
    "params.get('mode')==='register'",
    'registerFromAndroid',
    'function checkPasswordLeak(password)',
    'https://api.pwnedpasswords.com/range/',
    "crypto.subtle.digest('SHA-1'",
    "client.auth.signOut({scope:'others'})",
    "client.auth.signOut({scope:'local'})",
  ]) assert.ok(web.includes(token), 'Missing password recovery integration: ' + token);
});

test('Android opens the web recovery form so Supabase CAPTCHA can be completed', () => {
  const auth = fs.readFileSync('app/src/main/java/ru/nexchat/app/SupabaseAuth.kt', 'utf8');
  const activity = fs.readFileSync('app/src/main/java/ru/nexchat/app/MainActivity.kt', 'utf8');
  assert.doesNotMatch(auth, /fun recoverPassword\(/);
  assert.doesNotMatch(auth, /\/auth\/v1\/recover\?/);
  assert.match(activity, /mode=request-reset/);
  assert.doesNotMatch(activity, /email=/);
  assert.match(activity, /context\.startActivity\(Intent\(Intent\.ACTION_VIEW/);
  assert.match(activity, /Забыли пароль\?/);
  assert.match(activity, /mode=register/);
  assert.doesNotMatch(activity, /SupabaseAuth\.signUp\(/);
  assert.match(activity, /onSignOutOtherSessions/);
  assert.match(auth, /scope=others/);
  assert.match(auth, /scope=local/);
});
