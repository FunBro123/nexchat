-- Break recursive RLS checks between chats and chat_members.
create or replace function public.is_chat_member(p_chat_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (
    select 1
    from public.chat_members cm
    where cm.chat_id = p_chat_id
      and cm.user_id = auth.uid()
  );
$$;

revoke all on function public.is_chat_member(uuid) from public;
grant execute on function public.is_chat_member(uuid) to authenticated;

drop policy if exists "Members can read membership" on public.chat_members;
create policy "Members can read membership"
on public.chat_members
for select
to authenticated
using (public.is_chat_member(chat_id));

drop policy if exists "Members can read their chats" on public.chats;
create policy "Members can read their chats"
on public.chats
for select
to authenticated
using (public.is_chat_member(id));
