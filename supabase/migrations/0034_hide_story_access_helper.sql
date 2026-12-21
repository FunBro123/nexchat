-- Keep the story visibility predicate outside the exposed public API schema.
create schema if not exists private;
revoke all on schema private from public, anon;
grant usage on schema private to authenticated;
create or replace function private.can_view_story(p_story_id uuid, p_viewer_id uuid)
returns boolean language sql stable security definer set search_path = public, private, pg_temp as $$
  select exists (select 1 from public.stories s where s.id=p_story_id and s.expires_at>now() and (
    s.owner_id=p_viewer_id or s.audience='everyone'
    or (s.audience='contacts' and exists (
      select 1 from public.chat_members mine join public.chat_members theirs on theirs.chat_id=mine.chat_id
      join public.chats c on c.id=mine.chat_id where mine.user_id=p_viewer_id and theirs.user_id=s.owner_id and c.is_group=false))
    or (s.audience='close_friends' and exists (
      select 1 from public.story_close_friends cf where cf.owner_id=s.owner_id and cf.friend_id=p_viewer_id))
    or (s.audience in ('selected','contacts_except') and exists (
      select 1 from public.story_audience_users au where au.story_id=s.id and au.user_id=p_viewer_id
      and ((s.audience='selected' and au.included=true) or (s.audience='contacts_except' and au.included=false)))
      and (s.audience<>'contacts_except' or exists (
        select 1 from public.chat_members mine join public.chat_members theirs on theirs.chat_id=mine.chat_id
        join public.chats c on c.id=mine.chat_id where mine.user_id=p_viewer_id and theirs.user_id=s.owner_id and c.is_group=false)))
  ));
$$;
revoke all on function private.can_view_story(uuid,uuid) from public, anon;
grant execute on function private.can_view_story(uuid,uuid) to authenticated;
drop policy if exists stories_select_visible on public.stories;
create policy stories_select_visible on public.stories for select to authenticated using (owner_id=auth.uid() or private.can_view_story(id,auth.uid()));
drop policy if exists story_views_insert_visible on public.story_views;
create policy story_views_insert_visible on public.story_views for insert to authenticated with check (viewer_id=auth.uid() and private.can_view_story(story_id,auth.uid()));
drop policy if exists story_reactions_insert_visible on public.story_reactions;
create policy story_reactions_insert_visible on public.story_reactions for insert to authenticated with check (user_id=auth.uid() and private.can_view_story(story_id,auth.uid()));
drop policy if exists story_reactions_select_visible on public.story_reactions;
create policy story_reactions_select_visible on public.story_reactions for select to authenticated using (private.can_view_story(story_id,auth.uid()) or exists(select 1 from public.stories s where s.id=story_id and s.owner_id=auth.uid()));
drop policy if exists story_media_select_visible on storage.objects;
create policy story_media_select_visible on storage.objects for select to authenticated using (
 bucket_id='story-media' and ((storage.foldername(name))[1]=auth.uid()::text
 or private.can_view_story(((storage.foldername(name))[2])::uuid,auth.uid()))
);
drop function if exists public.can_view_story(uuid,uuid);
