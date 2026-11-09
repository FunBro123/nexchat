-- Public E2EE device-key directory. Private keys MUST remain on user devices.
create table if not exists public.e2ee_device_keys (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  device_id uuid not null,
  protocol_version integer not null default 1 check (protocol_version = 1),
  identity_public_key text not null check (char_length(identity_public_key) between 40 and 4096),
  signed_prekey_id bigint not null,
  signed_prekey_public text not null check (char_length(signed_prekey_public) between 40 and 4096),
  signed_prekey_signature text not null check (char_length(signed_prekey_signature) between 40 and 4096),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (user_id, device_id)
);
create index if not exists e2ee_device_keys_user_idx on public.e2ee_device_keys(user_id);
alter table public.e2ee_device_keys enable row level security;
revoke all on public.e2ee_device_keys from anon;
grant select, insert, update, delete on public.e2ee_device_keys to authenticated;

drop policy if exists "Chat peers can read E2EE public keys" on public.e2ee_device_keys;
drop policy if exists "Users manage own E2EE device keys" on public.e2ee_device_keys;
create policy "Chat peers can read E2EE public keys"
on public.e2ee_device_keys for select to authenticated
using (
  user_id = (select auth.uid())
  or exists (
    select 1
    from public.chat_members mine
    join public.chat_members peer on peer.chat_id = mine.chat_id
    where mine.user_id = (select auth.uid())
      and peer.user_id = e2ee_device_keys.user_id
  )
);
create policy "Users manage own E2EE device keys"
on public.e2ee_device_keys for all to authenticated
using (user_id = (select auth.uid()))
with check (user_id = (select auth.uid()));
