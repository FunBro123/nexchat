create or replace function public.is_community_owner(p_community_id uuid)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select exists (
    select 1 from public.communities c
    where c.id = p_community_id and c.owner_id = auth.uid()
  );
$$;

create or replace function public.is_community_admin(p_community_id uuid)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select exists (
    select 1 from public.community_members cm
    where cm.community_id = p_community_id
      and cm.user_id = auth.uid()
      and cm.role in ('owner','admin')
  );
$$;

revoke all on function public.is_community_owner(uuid) from public;
revoke all on function public.is_community_admin(uuid) from public;
grant execute on function public.is_community_owner(uuid) to authenticated;
grant execute on function public.is_community_admin(uuid) to authenticated;

drop policy if exists "Visible community memberships" on public.community_members;
create policy "Visible community memberships"
on public.community_members for select to authenticated
using (
  user_id = (select auth.uid())
  or public.is_community_admin(community_id)
  or exists (
    select 1 from public.communities c
    where c.id = community_members.community_id and c.visibility = 'public'
  )
);

drop policy if exists "Owners manage member roles" on public.community_members;
create policy "Owners manage member roles"
on public.community_members for update to authenticated
using (public.is_community_owner(community_id) and role <> 'owner')
with check (public.is_community_owner(community_id) and role in ('admin','member'));

drop policy if exists "Admins remove regular members" on public.community_members;
create policy "Admins remove regular members"
on public.community_members for delete to authenticated
using (
  user_id <> (select auth.uid())
  and role = 'member'
  and public.is_community_admin(community_id)
);

grant update, delete on public.community_members to authenticated;
