-- Keep chat ordering in sync with the newest message across all devices.
alter table public.chats
  add column if not exists last_message_at timestamptz;

update public.chats c
set last_message_at = latest.created_at
from (
  select chat_id, max(created_at) as created_at
  from public.messages
  group by chat_id
) as latest
where latest.chat_id = c.id
  and (c.last_message_at is null or c.last_message_at < latest.created_at);

create index if not exists chats_last_message_at_idx
  on public.chats (last_message_at desc nulls last, created_at desc);

create or replace function public.set_chat_last_message_at()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  update public.chats
  set last_message_at = greatest(coalesce(last_message_at, '-infinity'::timestamptz), new.created_at)
  where id = new.chat_id;
  return new;
end;
$$;

revoke all on function public.set_chat_last_message_at() from public, anon, authenticated;

drop trigger if exists messages_update_chat_last_message_at on public.messages;
create trigger messages_update_chat_last_message_at
after insert on public.messages
for each row
execute function public.set_chat_last_message_at();
