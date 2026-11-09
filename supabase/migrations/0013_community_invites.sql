create table if not exists public.community_invites (
  id uuid primary key default gen_random_uuid(),
  community_id uuid not null references public.communities(id) on delete cascade,
  token uuid not null unique default gen_random_uuid(),
  created_by uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  expires_at timestamptz not null,
  max_uses integer not null default 25 check (max_uses between 1 and 500),
  uses integer not null default 0 check (uses >= 0)
);
create index if not exists community_invites_community_idx on public.community_invites(community_id);
alter table public.community_invites enable row level security;
revoke all on public.community_invites from anon, authenticated;

create or replace function public.create_community_invite(
  p_community_id uuid,
  p_valid_hours integer default 168,
  p_max_uses integer default 25
)
returns uuid
language plpgsql
security definer
set search_path = public
as $$
declare
  v_token uuid;
begin
  if auth.uid() is null or not public.is_community_admin(p_community_id) then
    raise exception 'not_allowed';
  end if;
  insert into public.community_invites(community_id, created_by, expires_at, max_uses)
  values (
    p_community_id,
    auth.uid(),
    now() + make_interval(hours => greatest(1, least(coalesce(p_valid_hours, 168), 8760))),
    greatest(1, least(coalesce(p_max_uses, 25), 500))
  )
  returning token into v_token;
  return v_token;
end;
$$;

create or replace function public.redeem_community_invite(p_token uuid)
returns uuid
language plpgsql
security definer
set search_path = public
as $$
declare
  v_community_id uuid;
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

  update public.community_invites
  set uses = uses + 1
  where token = p_token and uses < max_uses;

  return v_community_id;
end;
$$;

revoke all on function public.create_community_invite(uuid, integer, integer) from public;
revoke all on function public.redeem_community_invite(uuid) from public;
grant execute on function public.create_community_invite(uuid, integer, integer) to authenticated;
grant execute on function public.redeem_community_invite(uuid) to authenticated;
