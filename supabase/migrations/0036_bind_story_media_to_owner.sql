alter table public.stories
  add constraint stories_media_path_owner_scope
  check (media_path like owner_id::text || '/' || id::text || '/%');

create or replace function private.can_view_story_media(p_owner_id uuid, p_story_id uuid, p_viewer_id uuid)
returns boolean language sql stable security definer set search_path = public, private, pg_temp as $$
  select exists (
    select 1 from public.stories s
    where s.id=p_story_id and s.owner_id=p_owner_id
      and private.can_view_story(s.id,p_viewer_id)
  );
$$;
revoke all on function private.can_view_story_media(uuid,uuid,uuid) from public, anon;
grant execute on function private.can_view_story_media(uuid,uuid,uuid) to authenticated;

drop policy if exists story_media_select_visible on storage.objects;
create policy story_media_select_visible on storage.objects for select to authenticated using (
  bucket_id='story-media' and (
    (storage.foldername(name))[1]=auth.uid()::text
    or private.can_view_story_media(
      ((storage.foldername(name))[1])::uuid,
      ((storage.foldername(name))[2])::uuid,
      auth.uid()
    )
  )
);
