-- NEXCHAT group chats: secure creation and admin-controlled invitations.
alter table public.chat_members
  add column if not exists role text not null default 'member';

alter table public.chat_members
  drop constraint if exists chat_members_role_check;
alter table public.chat_members
  add constraint chat_members_role_check check (role in ('admin', 'member'));

create or replace function public.create_group_chat(p_title text, p_usernames text[])
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  caller_id uuid := auth.uid();
  new_chat_id uuid;
  requested_count integer;
  matched_count integer;
begin
  if caller_id is null then raise exception 'Требуется авторизация'; end if;
  if p_title is null or char_length(btrim(p_title)) not between 1 and 60 then
    raise exception 'Название группы должно содержать от 1 до 60 символов';
  end if;
  if p_usernames is null then p_usernames := array[]::text[]; end if;
  select count(distinct lower(btrim(x))) into requested_count
  from unnest(p_usernames) as x
  where btrim(x) <> ''
    and not exists (
      select 1 from public.profiles self_profile
      where self_profile.id = caller_id
        and lower(self_profile.username) = lower(btrim(x))
    );
  if requested_count > 99 then raise exception 'В группу можно добавить не более 99 участников за раз'; end if;

  select count(distinct p.id) into matched_count
  from public.profiles p
  where lower(p.username) in (
    select lower(btrim(x)) from unnest(p_usernames) as x where btrim(x) <> ''
  ) and p.id <> caller_id;
  if matched_count <> requested_count then
    raise exception 'Один или несколько участников не найдены. Проверь ники без символа @';
  end if;

  insert into public.chats(title, is_group, created_by)
  values (btrim(p_title), true, caller_id)
  returning id into new_chat_id;

  insert into public.chat_members(chat_id, user_id, role)
  values (new_chat_id, caller_id, 'admin');

  insert into public.chat_members(chat_id, user_id, role)
  select new_chat_id, p.id, 'member'
  from public.profiles p
  where lower(p.username) in (
    select lower(btrim(x)) from unnest(p_usernames) as x where btrim(x) <> ''
  ) and p.id <> caller_id
  on conflict (chat_id, user_id) do nothing;

  return new_chat_id;
end;
$$;

revoke all on function public.create_group_chat(text, text[]) from public;
grant execute on function public.create_group_chat(text, text[]) to authenticated;

create or replace function public.add_group_member(p_chat_id uuid, p_username text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  caller_id uuid := auth.uid();
  target_id uuid;
begin
  if caller_id is null then raise exception 'Требуется авторизация'; end if;
  if not exists (
    select 1 from public.chats c
    join public.chat_members cm on cm.chat_id = c.id
    where c.id = p_chat_id and c.is_group and cm.user_id = caller_id and cm.role = 'admin'
  ) then raise exception 'Добавлять участников может только администратор'; end if;

  select id into target_id from public.profiles
  where lower(username) = lower(btrim(p_username)) limit 1;
  if target_id is null then raise exception 'Пользователь не найден'; end if;

  insert into public.chat_members(chat_id, user_id, role)
  values (p_chat_id, target_id, 'member')
  on conflict (chat_id, user_id) do nothing;
end;
$$;

revoke all on function public.add_group_member(uuid, text) from public;
grant execute on function public.add_group_member(uuid, text) to authenticated;
