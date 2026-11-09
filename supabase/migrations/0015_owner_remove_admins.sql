drop policy if exists "Admins remove regular members" on public.community_members;
create policy "Admins remove regular members"
on public.community_members for delete to authenticated
using (
  user_id <> (select auth.uid())
  and (
    (role = 'member' and public.is_community_admin(community_id))
    or (role = 'admin' and public.is_community_owner(community_id))
  )
);
grant delete on public.community_members to authenticated;
