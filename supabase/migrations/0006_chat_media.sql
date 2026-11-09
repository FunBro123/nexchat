-- NEXCHAT private chat media storage and attachment metadata.
alter table public.messages
  add column if not exists attachment_name text,
  add column if not exists attachment_mime text,
  add column if not exists attachment_size bigint;

alter table public.messages
  drop constraint if exists messages_message_type_check;
alter table public.messages
  add constraint messages_message_type_check
  check (message_type in ('text', 'image', 'video', 'file', 'audio'));

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
  'chat-media',
  'chat-media',
  false,
  52428800,
  array[
    'image/jpeg','image/png','image/webp',
    'video/mp4','video/webm','video/quicktime',
    'application/pdf',
    'text/plain',
    'application/zip',
    'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
  ]
)
on conflict (id) do update
set public = false,
    file_size_limit = 52428800,
    allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists "Chat members upload media" on storage.objects;
create policy "Chat members upload media"
on storage.objects for insert to authenticated
with check (
  bucket_id = 'chat-media'
  and exists (
    select 1 from public.chat_members cm
    where cm.chat_id::text = (storage.foldername(name))[1]
      and cm.user_id = auth.uid()
  )
);

drop policy if exists "Chat members read media" on storage.objects;
create policy "Chat members read media"
on storage.objects for select to authenticated
using (
  bucket_id = 'chat-media'
  and exists (
    select 1 from public.chat_members cm
    where cm.chat_id::text = (storage.foldername(name))[1]
      and cm.user_id = auth.uid()
  )
);

drop policy if exists "Chat members delete own uploaded media" on storage.objects;
create policy "Chat members delete own uploaded media"
on storage.objects for delete to authenticated
using (
  bucket_id = 'chat-media'
  and (storage.foldername(name))[2] = auth.uid()::text
  and exists (
    select 1 from public.chat_members cm
    where cm.chat_id::text = (storage.foldername(name))[1]
      and cm.user_id = auth.uid()
  )
);
