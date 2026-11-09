drop policy if exists "Caller can invite group call participants" on public.group_call_participants;
create policy "Caller can invite group call participants"
  on public.group_call_participants for insert to authenticated
  with check (
    exists (
      select 1 from public.group_call_sessions s
      join public.chat_members cm on cm.chat_id = s.chat_id
      where s.call_id = group_call_participants.call_id
        and s.caller_id = auth.uid()
        and cm.user_id = auth.uid()
        and s.status in ('ringing','ongoing')
    )
  );