-- NEXCHAT group membership listing and admin removal.
create or replace function public.list_group_members(p_chat_id uuid)
returns table(user_id uuid, username text, display_name text, role text)
language plpgsql
security definer
set search_path = ''
as $$
begin
  if auth.uid() is null or not exists (
    select 1 from public.chat_members cm
    where cm.chat_id = p_chat_id and cm.user_id = auth.uid()
  ) then
    raise exception 'Нет доступа к этой группе';
  end if;

  return query
  select cm.user_id, p.username, p.display_name, cm.role
  from public.chat_members cm
  join public.profiles p on p.id = cm.user_id
  where cm.chat_id = p_chat_id
  order by case when cm.role = 'admin' then 0 else 1 end, lower(p.display_name);
end;
$$;

revoke all on function public.list_group_members(uuid) from public;
grant execute on function public.list_group_members(uuid) to authenticated;

create or replace function public.remove_group_member(p_chat_id uuid, p_user_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  if auth.uid() is null or not exists (
    select 1 from public.chat_members cm
    where cm.chat_id = p_chat_id and cm.user_id = auth.uid() and cm.role = 'admin'
  ) then
    raise exception 'Удалять участников может только администратор';
  end if;
  if p_user_id = auth.uid() then
    raise exception 'Администратор не может удалить себя этой командой';
  end if;
  delete from public.chat_members
  where chat_id = p_chat_id and user_id = p_user_id and role <> 'admin';
  if not found then
    raise exception 'Участник не найден или его нельзя удалить';
  end if;
end;
$$;

revoke all on function public.remove_group_member(uuid, uuid) from public;
grant execute on function public.remove_group_member(uuid, uuid) to authenticated;
