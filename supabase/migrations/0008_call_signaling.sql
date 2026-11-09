create table if not exists public.call_signals (
  id uuid primary key default gen_random_uuid(),
  call_id uuid not null,
  chat_id uuid not null references public.chats(id) on delete cascade,
  from_user_id uuid not null references auth.users(id) on delete cascade,
  to_user_id uuid not null references auth.users(id) on delete cascade,
  signal_type text not null check (signal_type in ('offer','answer','ice','cancel','reject','busy','hangup')),
  payload jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);
create index if not exists call_signals_recipient_idx
  on public.call_signals (to_user_id, created_at desc);
create index if not exists call_signals_call_idx
  on public.call_signals (call_id, created_at asc);
alter table public.call_signals enable row level security;
drop policy if exists "Call participants can read signals" on public.call_signals;
create policy "Call participants can read signals"
  on public.call_signals for select to authenticated
  using (
    auth.uid() in (from_user_id, to_user_id)
    and exists (
      select 1 from public.chat_members cm
      where cm.chat_id = call_signals.chat_id and cm.user_id = auth.uid()
    )
  );
drop policy if exists "Chat members can send call signals" on public.call_signals;
create policy "Chat members can send call signals"
  on public.call_signals for insert to authenticated
  with check (
    from_user_id = auth.uid()
    and to_user_id <> auth.uid()
    and exists (
      select 1 from public.chat_members cm
      where cm.chat_id = call_signals.chat_id and cm.user_id = auth.uid()
    )
    and exists (
      select 1 from public.chat_members cm
      where cm.chat_id = call_signals.chat_id and cm.user_id = call_signals.to_user_id
    )
  );
drop policy if exists "Call participants can delete signals" on public.call_signals;
create policy "Call participants can delete signals"
  on public.call_signals for delete to authenticated
  using (
    auth.uid() in (from_user_id, to_user_id)
    and exists (
      select 1 from public.chat_members cm
      where cm.chat_id = call_signals.chat_id and cm.user_id = auth.uid()
    )
  );
grant select, insert, delete on public.call_signals to authenticated;
