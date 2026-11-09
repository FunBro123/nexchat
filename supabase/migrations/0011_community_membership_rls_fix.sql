drop policy if exists "Visible community memberships" on public.community_members;
create policy "Visible community memberships"
on public.community_members
for select
to authenticated
using (user_id = (select auth.uid()));
