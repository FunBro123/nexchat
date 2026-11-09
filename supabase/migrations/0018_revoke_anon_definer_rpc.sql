-- SECURITY DEFINER RPCs must never be callable by unauthenticated clients.
-- Authenticated grants are retained for application RPCs that perform their own auth.uid()/membership checks.
revoke execute on function public.add_group_member(uuid, text) from anon;
revoke execute on function public.create_community_invite(uuid, integer, integer) from anon;
revoke execute on function public.create_direct_chat(text) from anon;
revoke execute on function public.create_group_chat(text, text[]) from anon;
revoke execute on function public.handle_new_user_profile() from anon;
revoke execute on function public.is_community_admin(uuid) from anon;
revoke execute on function public.is_community_owner(uuid) from anon;
revoke execute on function public.list_group_members(uuid) from anon;
revoke execute on function public.redeem_community_invite(uuid) from anon;
revoke execute on function public.remove_group_member(uuid, uuid) from anon;
