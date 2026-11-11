create table if not exists public.message_receipts (
  message_id uuid not null references public.messages(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  read_at timestamptz not null default now(),
  primary key (message_id, user_id)
);

create index if not exists message_receipts_user_read_at_idx
  on public.message_receipts (user_id, read_at desc);

alter table public.message_receipts enable row level security;

drop policy if exists "Chat members can read message receipts" on public.message_receipts;
create policy "Chat members can read message receipts"
on public.message_receipts
for select
to authenticated
using (
  exists (
    select 1
    from public.messages m
    join public.chat_members cm on cm.chat_id = m.chat_id
    where m.id = message_receipts.message_id
      and cm.user_id = (select auth.uid())
  )
);

drop policy if exists "Users can mark incoming messages as read" on public.message_receipts;
create policy "Users can mark incoming messages as read"
on public.message_receipts
for insert
to authenticated
with check (
  user_id = (select auth.uid())
  and exists (
    select 1
    from public.messages m
    join public.chat_members cm on cm.chat_id = m.chat_id
    where m.id = message_receipts.message_id
      and cm.user_id = (select auth.uid())
      and m.sender_id <> (select auth.uid())
  )
);

grant select, insert on public.message_receipts to authenticated;