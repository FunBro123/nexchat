create table if not exists public.call_history (
  call_id uuid primary key,
  chat_id uuid not null references public.chats(id) on delete cascade,
  caller_id uuid not null references auth.users(id) on delete cascade,
  callee_id uuid not null references auth.users(id) on delete cascade,
  media_type text not null check (media_type in ('audio','video')),
  status text not null default 'ringing'
    check (status in ('ringing','ongoing','completed','missed','rejected','cancelled','failed')),
  started_at timestamptz not null default now(),
  ended_at timestamptz,
  duration_seconds bigint not null default 0 check (duration_seconds >= 0),
  constraint call_history_distinct_users check (caller_id <> callee_id)
);
create index if not exists call_history_chat_started_idx
  on public.call_history (chat_id, started_at desc);
create index if not exists call_history_caller_started_idx
  on public.call_history (caller_id, started_at desc);
create index if not exists call_history_callee_started_idx
  on public.call_history (callee_id, started_at desc);

alter table public.call_history enable row level security;
drop policy if exists "Call participants can read history" on public.call_history;
create policy "Call participants can read history"
  on public.call_history for select to authenticated
  using (
    auth.uid() in (caller_id, callee_id)
    and exists (
      select 1 from public.chat_members cm
      where cm.chat_id = call_history.chat_id and cm.user_id = auth.uid()
    )
  );

drop policy if exists "Chat members can create call history" on public.call_history;
create policy "Chat members can create call history"
  on public.call_history for insert to authenticated
  with check (
    caller_id = auth.uid()
    and callee_id <> auth.uid()
    and exists (
      select 1 from public.chat_members cm
      where cm.chat_id = call_history.chat_id and cm.user_id = auth.uid()
    )
    and exists (
      select 1 from public.chat_members cm
      where cm.chat_id = call_history.chat_id and cm.user_id = call_history.callee_id
    )
  );

drop policy if exists "Call participants can update history" on public.call_history;
create policy "Call participants can update history"
  on public.call_history for update to authenticated
  using (
    auth.uid() in (caller_id, callee_id)
    and exists (
      select 1 from public.chat_members cm
      where cm.chat_id = call_history.chat_id and cm.user_id = auth.uid()
    )
  )
  with check (
    auth.uid() in (caller_id, callee_id)
    and exists (
      select 1 from public.chat_members cm
      where cm.chat_id = call_history.chat_id and cm.user_id = auth.uid()
    )
  );

grant select, insert, update on public.call_history to authenticated;
