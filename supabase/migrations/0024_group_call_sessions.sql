create table if not exists public.group_call_sessions (
  call_id uuid primary key,
  chat_id uuid not null references public.chats(id) on delete cascade,
  caller_id uuid not null references auth.users(id) on delete cascade,
  media_type text not null check (media_type in ('audio','video')),
  status text not null default 'ringing'
    check (status in ('ringing','ongoing','completed','cancelled','failed')),
  created_at timestamptz not null default now(),
  ended_at timestamptz,
  duration_seconds bigint not null default 0 check (duration_seconds >= 0)
);
create table if not exists public.group_call_participants (
  call_id uuid not null references public.group_call_sessions(call_id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  status text not null default 'invited'
    check (status in ('invited','ringing','joined','declined','left','missed')),
  invited_at timestamptz not null default now(),
  joined_at timestamptz,
  left_at timestamptz,
  primary key (call_id, user_id)
);
create index if not exists group_call_sessions_chat_created_idx
  on public.group_call_sessions (chat_id, created_at desc);
create index if not exists group_call_participants_user_status_idx
  on public.group_call_participants (user_id, status, invited_at desc);
alter table public.group_call_sessions enable row level security;
alter table public.group_call_participants enable row level security;
create policy "Chat members can read group call sessions"
  on public.group_call_sessions for select to authenticated
  using (exists (select 1 from public.chat_members cm where cm.chat_id = group_call_sessions.chat_id and cm.user_id = auth.uid()));
create policy "Chat members can create group call sessions"
  on public.group_call_sessions for insert to authenticated
  with check (caller_id = auth.uid() and exists (select 1 from public.chat_members cm where cm.chat_id = group_call_sessions.chat_id and cm.user_id = auth.uid()));
create policy "Caller can update group call sessions"
  on public.group_call_sessions for update to authenticated
  using (caller_id = auth.uid() and exists (select 1 from public.chat_members cm where cm.chat_id = group_call_sessions.chat_id and cm.user_id = auth.uid()))
  with check (caller_id = auth.uid() and exists (select 1 from public.chat_members cm where cm.chat_id = group_call_sessions.chat_id and cm.user_id = auth.uid()));
create policy "Chat members can read group call participants"
  on public.group_call_participants for select to authenticated
  using (exists (select 1 from public.group_call_sessions s join public.chat_members cm on cm.chat_id = s.chat_id where s.call_id = group_call_participants.call_id and cm.user_id = auth.uid()));
create policy "Members can join group calls"
  on public.group_call_participants for insert to authenticated
  with check (user_id = auth.uid() and exists (select 1 from public.group_call_sessions s join public.chat_members cm on cm.chat_id = s.chat_id where s.call_id = group_call_participants.call_id and cm.user_id = auth.uid() and s.status in ('ringing','ongoing')));
create policy "Participants can update own group call status"
  on public.group_call_participants for update to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy "Participants can leave group calls"
  on public.group_call_participants for delete to authenticated
  using (user_id = auth.uid());
