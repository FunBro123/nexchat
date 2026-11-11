-- Revert APK/EXE attachment MIME additions; keep the original chat-media allowlist.
update storage.buckets
set allowed_mime_types = array_remove(
  array_remove(allowed_mime_types, 'application/vnd.android.package-archive'),
  'application/x-msdownload'
)
where id = 'chat-media';
