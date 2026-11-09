create table if not exists public.communities (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null references auth.users(id) on delete cascade,
  name text not null check (char_length(trim(name)) between 2 and 60),
  description text not null default '' check (char_length(description) <= 500),
  visibility text not null default 'public' check (visibility in ('public','private')),
  created_at timestamptz not null default now()
);
create index if not exists communities_created_idx on public.communities(created_at desc);

create table if not exists public.community_members (
  community_id uuid not null references public.communities(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role text not null default 'member' check (role in ('owner','admin','member')),
  joined_at timestamptz not null default now(),
  primary key (community_id, user_id)
);
create index if not exists community_members_user_idx on public.community_members(user_id);

create table if not exists public.community_channels (
  id uuid primary key default gen_random_uuid(),
  community_id uuid not null references public.communities(id) on delete cascade,
  name text not null check (char_length(trim(name)) between 2 and 40),
  description text not null default '' check (char_length(description) <= 300),
  is_announcement boolean not null default false,
  created_by uuid not null references auth.users(id),
  created_at timestamptz not null default now(),
  unique (community_id, name)
);
create index if not exists community_channels_community_idx on public.community_channels(community_id, created_at);

create table if not exists public.community_messages (
  id uuid primary key default gen_random_uuid(),
  channel_id uuid not null references public.community_channels(id) on delete cascade,
  sender_id uuid not null references auth.users(id) on delete cascade,
  body text not null check (char_length(trim(body)) between 1 and 4000),
  created_at timestamptz not null default now()
);
create index if not exists community_messages_channel_idx on public.community_messages(channel_id, created_at);

alter table public.communities enable row level security;
alter table public.community_members enable row level security;
alter table public.community_channels enable row level security;
alter table public.community_messages enable row level security;

drop policy if exists "Visible communities" on public.communities;
create policy "Visible communities" on public.communities for select to authenticated
using (
  visibility = 'public'
  or owner_id = (select auth.uid())
  or exists (select 1 from public.community_members cm where cm.community_id = id and cm.user_id = (select auth.uid()))
);
drop policy if exists "Users create own communities" on public.communities;
create policy "Users create own communities" on public.communities for insert to authenticated
with check (owner_id = (select auth.uid()));
drop policy if exists "Owners update communities" on public.communities;
create policy "Owners update communities" on public.communities for update to authenticated
using (owner_id = (select auth.uid()))
with check (owner_id = (select auth.uid()));

drop policy if exists "Visible community memberships" on public.community_members;
create policy "Visible community memberships" on public.community_members for select to authenticated
using (
  user_id = (select auth.uid())
  or exists (select 1 from public.communities c where c.id = community_id and c.visibility = 'public')
);
drop policy if exists "Join public communities or own community" on public.community_members;
create policy "Join public communities or own community" on public.community_members for insert to authenticated
with check (
  user_id = (select auth.uid())
  and exists (
    select 1 from public.communities c
    where c.id = community_id
      and (c.owner_id = (select auth.uid()) or c.visibility = 'public')
  )
);
drop policy if exists "Leave own community" on public.community_members;
create policy "Leave own community" on public.community_members for delete to authenticated
using (user_id = (select auth.uid()) and role <> 'owner');

drop policy if exists "Visible community channels" on public.community_channels;
create policy "Visible community channels" on public.community_channels for select to authenticated
using (
  exists (
    select 1 from public.communities c
    where c.id = community_id
      and (
        c.visibility = 'public'
        or exists (select 1 from public.community_members cm where cm.community_id = c.id and cm.user_id = (select auth.uid()))
      )
  )
);
drop policy if exists "Members create channels" on public.community_channels;
create policy "Members create channels" on public.community_channels for insert to authenticated
with check (
  created_by = (select auth.uid())
  and exists (
    select 1 from public.community_members cm
    where cm.community_id = community_channels.community_id and cm.user_id = (select auth.uid()) and cm.role in ('owner','admin')
  )
);
drop policy if exists "Admins update channels" on public.community_channels;
create policy "Admins update channels" on public.community_channels for update to authenticated
using (
  exists (select 1 from public.community_members cm where cm.community_id = community_channels.community_id and cm.user_id = (select auth.uid()) and cm.role in ('owner','admin'))
)
with check (
  exists (select 1 from public.community_members cm where cm.community_id = community_channels.community_id and cm.user_id = (select auth.uid()) and cm.role in ('owner','admin'))
);

drop policy if exists "Members read community messages" on public.community_messages;
create policy "Members read community messages" on public.community_messages for select to authenticated
using (
  exists (
    select 1 from public.community_channels ch
    join public.community_members cm on cm.community_id = ch.community_id
    where ch.id = channel_id and cm.user_id = (select auth.uid())
  )
);
drop policy if exists "Members send community messages" on public.community_messages;
create policy "Members send community messages" on public.community_messages for insert to authenticated
with check (
  sender_id = (select auth.uid())
  and exists (
    select 1 from public.community_channels ch
    join public.community_members cm on cm.community_id = ch.community_id
    where ch.id = channel_id
      and cm.user_id = (select auth.uid())
      and (not ch.is_announcement or cm.role in ('owner','admin'))
  )
);

grant select, insert, update on public.communities to authenticated;
grant select, insert, delete on public.community_members to authenticated;
grant select, insert, update on public.community_channels to authenticated;
grant select, insert on public.community_messages to authenticated;
