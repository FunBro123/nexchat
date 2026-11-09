drop policy if exists "Caller can invite group call participants" on public.group_call_participants;
create policy "Caller can invite group call participants"
  on public.group_call_participants for insert to authenticated
  with check (
    exists (
      select 1
      from public.group_call_sessions s
      join public.chat_members caller_member
        on caller_member.chat_id = s.chat_id and caller_member.user_id = auth.uid()
      join public.chat_members invited_member
        on invited_member.chat_id = s.chat_id and invited_member.user_id = group_call_participants.user_id
      where s.call_id = group_call_participants.call_id
        and s.caller_id = auth.uid()
        and s.status in ('ringing','ongoing')
    )
  );