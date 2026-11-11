-- Fix group invitations: normalize @ prefixes, match usernames case-insensitively,
-- and allow an exact display name only when it uniquely identifies one profile.
create or replace function public.add_group_member(p_chat_id uuid, p_username text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  caller_id uuid := auth.uid();
  target_id uuid;
  normalized_name text;
  display_match_count integer := 0;
begin
  if caller_id is null then
    raise exception 'Требуется авторизация';
  end if;

  if not exists (
    select 1
    from public.chats c
    join public.chat_members cm on cm.chat_id = c.id
    where c.id = p_chat_id
      and c.is_group
      and cm.user_id = caller_id
      and cm.role = 'admin'
  ) then
    raise exception 'Добавлять участников может только администратор';
  end if;

  normalized_name := lower(regexp_replace(btrim(coalesce(p_username, '')), '^@+', ''));

  if normalized_name = '' then
    raise exception 'Введи ник пользователя';
  end if;

  select p.id
    into target_id
  from public.profiles p
  where lower(btrim(p.username)) = normalized_name
  limit 1;

  if target_id is null then
    select count(*)
      into display_match_count
    from public.profiles p
    where lower(btrim(coalesce(p.display_name, ''))) = normalized_name
      and p.id <> caller_id;

    if display_match_count = 1 then
      select p.id
        into target_id
      from public.profiles p
      where lower(btrim(coalesce(p.display_name, ''))) = normalized_name
        and p.id <> caller_id
      limit 1;
    elsif display_match_count > 1 then
      raise exception 'Найдено несколько пользователей с таким именем. Введи точный @ник';
    end if;
  end if;

  if target_id is null then
    raise exception 'Пользователь не найден. Проверь ник или попроси пользователя создать профиль и установить ник';
  end if;

  if target_id = caller_id then
    raise exception 'Ты уже состоишь в этой группе';
  end if;

  insert into public.chat_members(chat_id, user_id, role)
  values (p_chat_id, target_id, 'member')
  on conflict (chat_id, user_id) do nothing;
end;
$$;

revoke all on function public.add_group_member(uuid, text) from public;
grant execute on function public.add_group_member(uuid, text) to authenticated;
