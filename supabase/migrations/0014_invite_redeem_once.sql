create or replace function public.redeem_community_invite(p_token uuid)
returns uuid
language plpgsql
security definer
set search_path = public
as $$
declare
  v_community_id uuid;
  v_inserted integer;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;

  select community_id into v_community_id
  from public.community_invites
  where token = p_token
    and expires_at > now()
    and uses < max_uses
  for update;

  if v_community_id is null then raise exception 'invite_invalid_or_expired'; end if;

  insert into public.community_members(community_id, user_id, role)
  values (v_community_id, auth.uid(), 'member')
  on conflict (community_id, user_id) do nothing;

  get diagnostics v_inserted = row_count;
  if v_inserted > 0 then
    update public.community_invites
    set uses = uses + 1
    where token = p_token and uses < max_uses;
  end if;

  return v_community_id;
end;
$$;
revoke all on function public.redeem_community_invite(uuid) from public;
grant execute on function public.redeem_community_invite(uuid) to authenticated;
