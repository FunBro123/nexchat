-- Allow Android application packages as private chat attachments.
update storage.buckets
set allowed_mime_types = array(
  select distinct mime
  from unnest(coalesce(allowed_mime_types, array[]::text[]) || array[
    'application/vnd.android.package-archive',
    'application/x-msdownload'
  ]::text[]) as mime
)
where id = 'chat-media';
