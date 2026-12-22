const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

test('admin panel authenticates through the persistent throttle before protected actions', () => {
  const panel = fs.readFileSync('web/admin.html', 'utf8');
  assert.match(panel, /db\.rpc\('admin_authenticate',\{p_password:adminPassword\}\)/);
  assert.match(panel, /await verifyAdminPassword\(\);const \{data,error\}=await db\.rpc\('admin_list_profiles'/);
  assert.match(panel, /await verifyAdminPassword\(\);const \{data,error\}=await db\.rpc\('admin_list_audit'/);
  assert.match(panel, /await verifyAdminPassword\(\);let args/);
  assert.match(panel, /Временная блокировка после нескольких попыток|временная блокировка после нескольких попыток/i);
});

test('admin rate-limit migration stores failed attempts without raising on invalid passwords', () => {
  const migration = fs.readFileSync('supabase/migrations/0050_admin_password_rate_limit.sql', 'utf8');
  assert.match(migration, /private\.admin_auth_attempts/);
  assert.match(migration, /failed_attempts >= 0 AND failed_attempts <= 5/);
  assert.match(migration, /interval '15 minutes'/);
  assert.match(migration, /RETURN false/);
  assert.match(migration, /CREATE OR REPLACE FUNCTION public\.admin_authenticate/);
  assert.match(migration, /IF NOT private\.verify_admin_password_throttled\(p_password\) THEN\s+RETURN;/);
});
