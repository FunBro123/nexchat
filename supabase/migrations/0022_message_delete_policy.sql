drop policy if exists "Authors can delete own messages" on public.messages;

create policy "Authors can delete own messages"
on public.messages
for delete
to authenticated
using (
    sender_id = auth.uid()
    and exists (
        select 1
        from public.chat_members cm
        where cm.chat_id = messages.chat_id
          and cm.user_id = auth.uid()
    )
);
