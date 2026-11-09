-- NEXCHAT: private-by-default user discovery and direct messaging.
-- Apply after 0001_nexchat_schema.sql in Supabase SQL Editor.

alter table public.profiles
  add column if not exists username text;

-- Give existing profiles stable usernames before enforcing uniqueness.
update public.profiles
set username = 'user_' || replace(left(id::text, 8), '-', '')
where username is null or btrim(username) = '';

create unique index if not exists profiles_username_lower_uidx
  on public.profiles (lower(username));

alter table public.profiles
  alter column username set not null;

alter table public.profiles
  drop constraint if exists profiles_username_format_check;

alter table public.profiles
  add constraint profiles_username_format_check
  check (username ~ '^[A-Za-z0-9_]{3,24}

-- Create a profile automatically for every new account.
create or replace function public.handle_new_user_profile()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  base_name text;
begin
  base_name := lower(regexp_replace(split_part(coalesce(new.email, 'user'), '@', 1), '[^A-Za-z0-9_]', '', 'g'));
  if char_length(base_name) < 3 then
    base_name := 'user';
  end if;

  insert into public.profiles (id, display_name, username)
  values (
    new.id,
    coalesce(nullif(split_part(coalesce(new.email, ''), '@', 1), ''), 'Пользователь'),
    left(base_name, 15) || '_' || replace(left(new.id::text, 8), '-', '')
  )
  on conflict (id) do nothing;

  return new;
end;
$$;

drop trigger if exists on_auth_user_created_profile on auth.users;
create trigger on_auth_user_created_profile
after insert on auth.users
for each row execute procedure public.handle_new_user_profile();

-- Backfill profiles for accounts that existed before this migration.
insert into public.profiles (id, display_name, username)
select
  u.id,
  coalesce(nullif(split_part(coalesce(u.email, ''), '@', 1), ''), 'Пользователь'),
  'user_' || replace(left(u.id::text, 8), '-', '')
from auth.users u
on conflict (id) do nothing;

-- Only authenticated users can discover basic profile fields.
drop policy if exists "Profiles visible to signed-in members" on public.profiles;
create policy "Profiles discoverable by authenticated users"
on public.profiles for select to authenticated
using (true);

-- A SECURITY DEFINER RPC validates the caller and creates both membership rows.
create or replace function public.create_direct_chat(p_username text)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  caller_id uuid := auth.uid();
  target_id uuid;
  new_chat_id uuid;
begin
  if caller_id is null then
    raise exception 'Требуется авторизация';
  end if;

  select p.id into target_id
  from public.profiles p
  where lower(p.username) = lower(trim(p_username))
    and p.id <> caller_id
  limit 1;

  if target_id is null then
    raise exception 'Пользователь не найден';
  end if;

  select c.id into new_chat_id
  from public.chats c
  where c.is_group = false
    and exists (
      select 1 from public.chat_members a
      where a.chat_id = c.id and a.user_id = caller_id
    )
    and exists (
      select 1 from public.chat_members b
      where b.chat_id = c.id and b.user_id = target_id
    )
    and (
      select count(*) from public.chat_members m where m.chat_id = c.id
    ) = 2
  limit 1;

  if new_chat_id is not null then
    return new_chat_id;
  end if;

  insert into public.chats (is_group, created_by)
  values (false, caller_id)
  returning id into new_chat_id;

  insert into public.chat_members (chat_id, user_id)
  values (new_chat_id, caller_id), (new_chat_id, target_id);

  return new_chat_id;
end;
$$;

revoke all on function public.create_direct_chat(text) from public;
grant execute on function public.create_direct_chat(text) to authenticated;

-- Enable Realtime delivery for messages (safe to run more than once).
do $$
begin
  if not exists (
    select 1
    from pg_publication_tables
    where pubname = 'supabase_realtime'
      and schemaname = 'public'
      and tablename = 'messages'
  ) then
    alter publication supabase_realtime add table public.messages;
  end if;
exception
  when undefined_object then
    raise notice 'supabase_realtime publication is unavailable; enable Realtime in Supabase dashboard';
end;
$$;
);

-- Create a profile automatically for every new account.
create or replace function public.handle_new_user_profile()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  base_name text;
begin
  base_name := lower(regexp_replace(split_part(coalesce(new.email, 'user'), '@', 1), '[^A-Za-z0-9_]', '', 'g'));
  if char_length(base_name) < 3 then
    base_name := 'user';
  end if;

  insert into public.profiles (id, display_name, username)
  values (
    new.id,
    coalesce(nullif(split_part(coalesce(new.email, ''), '@', 1), ''), 'Пользователь'),
    left(base_name, 15) || '_' || replace(left(new.id::text, 8), '-', '')
  )
  on conflict (id) do nothing;

  return new;
end;
$$;

drop trigger if exists on_auth_user_created_profile on auth.users;
create trigger on_auth_user_created_profile
after insert on auth.users
for each row execute procedure public.handle_new_user_profile();

-- Backfill profiles for accounts that existed before this migration.
insert into public.profiles (id, display_name, username)
select
  u.id,
  coalesce(nullif(split_part(coalesce(u.email, ''), '@', 1), ''), 'Пользователь'),
  'user_' || replace(left(u.id::text, 8), '-', '')
from auth.users u
on conflict (id) do nothing;

-- Only authenticated users can discover basic profile fields.
drop policy if exists "Profiles visible to signed-in members" on public.profiles;
create policy "Profiles discoverable by authenticated users"
on public.profiles for select to authenticated
using (true);

-- A SECURITY DEFINER RPC validates the caller and creates both membership rows.
create or replace function public.create_direct_chat(p_username text)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  caller_id uuid := auth.uid();
  target_id uuid;
  new_chat_id uuid;
begin
  if caller_id is null then
    raise exception 'Требуется авторизация';
  end if;

  select p.id into target_id
  from public.profiles p
  where lower(p.username) = lower(trim(p_username))
    and p.id <> caller_id
  limit 1;

  if target_id is null then
    raise exception 'Пользователь не найден';
  end if;

  select c.id into new_chat_id
  from public.chats c
  where c.is_group = false
    and exists (
      select 1 from public.chat_members a
      where a.chat_id = c.id and a.user_id = caller_id
    )
    and exists (
      select 1 from public.chat_members b
      where b.chat_id = c.id and b.user_id = target_id
    )
    and (
      select count(*) from public.chat_members m where m.chat_id = c.id
    ) = 2
  limit 1;

  if new_chat_id is not null then
    return new_chat_id;
  end if;

  insert into public.chats (is_group, created_by)
  values (false, caller_id)
  returning id into new_chat_id;

  insert into public.chat_members (chat_id, user_id)
  values (new_chat_id, caller_id), (new_chat_id, target_id);

  return new_chat_id;
end;
$$;

revoke all on function public.create_direct_chat(text) from public;
grant execute on function public.create_direct_chat(text) to authenticated;

-- Enable Realtime delivery for messages (safe to run more than once).
do $$
begin
  if not exists (
    select 1
    from pg_publication_tables
    where pubname = 'supabase_realtime'
      and schemaname = 'public'
      and tablename = 'messages'
  ) then
    alter publication supabase_realtime add table public.messages;
  end if;
exception
  when undefined_object then
    raise notice 'supabase_realtime publication is unavailable; enable Realtime in Supabase dashboard';
end;
$$;
