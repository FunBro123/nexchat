-- NEXCHAT Stories: private media, per-story audience, viewers and reactions.
create table if not exists public.stories (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null references auth.users(id) on delete cascade,
  media_path text not null,
  media_mime text not null check (media_mime like 'image/%' or media_mime like 'video/%'),
  caption text not null default '' check (char_length(caption) <= 500),
  audience text not null default 'contacts' check (audience in ('everyone','contacts','close_friends','selected','contacts_except')),
  created_at timestamptz not null default now(),
  expires_at timestamptz not null default (now() + interval '24 hours'),
  check (expires_at > created_at and expires_at <= created_at + interval '25 hours')
);
create index if not exists stories_owner_created_idx on public.stories(owner_id, created_at desc);
create index if not exists stories_expiry_idx on public.stories(expires_at);
create table if not exists public.story_audience_users (
  story_id uuid not null references public.stories(id) on delete cascade,
  owner_id uuid not null references auth.users(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  included boolean not null default true,
  created_at timestamptz not null default now(),
  primary key (story_id, user_id)
);
create index if not exists story_audience_users_user_idx on public.story_audience_users(user_id, story_id);
create table if not exists public.story_close_friends (
  owner_id uuid not null references auth.users(id) on delete cascade,
  friend_id uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (owner_id, friend_id),
  check (owner_id <> friend_id)
);
create index if not exists story_close_friends_friend_idx on public.story_close_friends(friend_id, owner_id);
create or replace function public.can_view_story(p_story_id uuid, p_viewer_id uuid)
returns boolean language sql stable security definer set search_path = public, pg_temp as $$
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
revoke all on function public.can_view_story(uuid,uuid) from public;
grant execute on function public.can_view_story(uuid,uuid) to authenticated;
alter table public.stories enable row level security;
alter table public.story_audience_users enable row level security;
alter table public.story_close_friends enable row level security;
drop policy if exists stories_select_visible on public.stories;
create policy stories_select_visible on public.stories for select to authenticated using (owner_id=auth.uid() or public.can_view_story(id,auth.uid()));
drop policy if exists stories_insert_own on public.stories;
create policy stories_insert_own on public.stories for insert to authenticated with check (owner_id=auth.uid());
drop policy if exists stories_update_own on public.stories;
create policy stories_update_own on public.stories for update to authenticated using (owner_id=auth.uid()) with check (owner_id=auth.uid());
drop policy if exists stories_delete_own on public.stories;
create policy stories_delete_own on public.stories for delete to authenticated using (owner_id=auth.uid());
drop policy if exists story_audience_select_own on public.story_audience_users;
create policy story_audience_select_own on public.story_audience_users for select to authenticated using (owner_id=auth.uid());
drop policy if exists story_audience_insert_own on public.story_audience_users;
create policy story_audience_insert_own on public.story_audience_users for insert to authenticated with check (owner_id=auth.uid() and exists(select 1 from public.stories s where s.id=story_id and s.owner_id=auth.uid()));
drop policy if exists story_audience_delete_own on public.story_audience_users;
create policy story_audience_delete_own on public.story_audience_users for delete to authenticated using (owner_id=auth.uid());
drop policy if exists story_close_friends_select_own on public.story_close_friends;
create policy story_close_friends_select_own on public.story_close_friends for select to authenticated using (owner_id=auth.uid());
drop policy if exists story_close_friends_insert_own on public.story_close_friends;
create policy story_close_friends_insert_own on public.story_close_friends for insert to authenticated with check (owner_id=auth.uid());
drop policy if exists story_close_friends_delete_own on public.story_close_friends;
create policy story_close_friends_delete_own on public.story_close_friends for delete to authenticated using (owner_id=auth.uid());
create table if not exists public.story_views (
  story_id uuid not null references public.stories(id) on delete cascade,
  viewer_id uuid not null references auth.users(id) on delete cascade,
  viewed_at timestamptz not null default now(),
  primary key(story_id,viewer_id)
);
alter table public.story_views enable row level security;
drop policy if exists story_views_select_owner_or_viewer on public.story_views;
create policy story_views_select_owner_or_viewer on public.story_views for select to authenticated using (viewer_id=auth.uid() or exists(select 1 from public.stories s where s.id=story_id and s.owner_id=auth.uid()));
drop policy if exists story_views_insert_visible on public.story_views;
create policy story_views_insert_visible on public.story_views for insert to authenticated with check (viewer_id=auth.uid() and public.can_view_story(story_id,auth.uid()));
create table if not exists public.story_reactions (
  story_id uuid not null references public.stories(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  emoji text not null check(char_length(emoji) between 1 and 16),
  created_at timestamptz not null default now(),
  primary key(story_id,user_id,emoji)
);
alter table public.story_reactions enable row level security;
drop policy if exists story_reactions_select_visible on public.story_reactions;
create policy story_reactions_select_visible on public.story_reactions for select to authenticated using (public.can_view_story(story_id,auth.uid()) or exists(select 1 from public.stories s where s.id=story_id and s.owner_id=auth.uid()));
drop policy if exists story_reactions_insert_visible on public.story_reactions;
create policy story_reactions_insert_visible on public.story_reactions for insert to authenticated with check(user_id=auth.uid() and public.can_view_story(story_id,auth.uid()));
drop policy if exists story_reactions_delete_own on public.story_reactions;
create policy story_reactions_delete_own on public.story_reactions for delete to authenticated using(user_id=auth.uid());
insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values('story-media','story-media',false,52428800,array['image/jpeg','image/png','image/webp','image/gif','video/mp4','video/webm','video/quicktime','video/3gpp'])
on conflict(id) do update set public=false,file_size_limit=52428800,allowed_mime_types=excluded.allowed_mime_types;
drop policy if exists story_media_insert_own on storage.objects;
create policy story_media_insert_own on storage.objects for insert to authenticated with check(bucket_id='story-media' and (storage.foldername(name))[1]=auth.uid()::text);
drop policy if exists story_media_select_visible on storage.objects;
create policy story_media_select_visible on storage.objects for select to authenticated using(bucket_id='story-media' and ((storage.foldername(name))[1]=auth.uid()::text or public.can_view_story(((storage.foldername(name))[2])::uuid,auth.uid())));
drop policy if exists story_media_delete_own on storage.objects;
create policy story_media_delete_own on storage.objects for delete to authenticated using(bucket_id='story-media' and (storage.foldername(name))[1]=auth.uid()::text);
