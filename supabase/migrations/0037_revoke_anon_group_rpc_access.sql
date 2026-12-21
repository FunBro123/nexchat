-- Restrict chat membership helpers and destructive group RPCs to signed-in callers.
-- Both functions validate auth.uid() internally; anonymous execution is never needed.
revoke execute on function public.delete_group_chat(uuid) from public, anon;
grant execute on function public.delete_group_chat(uuid) to authenticated, service_role;

revoke execute on function public.is_chat_member(uuid) from public, anon;
grant execute on function public.is_chat_member(uuid) to authenticated, service_role;
