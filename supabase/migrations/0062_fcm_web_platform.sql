-- Allow Firebase Cloud Messaging tokens from Android and supported web browsers.
-- The original table was created with Android-only platform validation.
alter table public.fcm_device_tokens
  drop constraint if exists fcm_device_tokens_platform_check;

alter table public.fcm_device_tokens
  add constraint fcm_device_tokens_platform_check
  check (platform in ('android', 'web'));
