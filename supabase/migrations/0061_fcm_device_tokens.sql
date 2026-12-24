-- FCM registration tokens are bearer-like delivery credentials.
-- Store only encrypted tokens and hashes; clients have no direct table access.
create table if not exists public.fcm_device_tokens (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    platform text not null default 'android' check (platform = 'android'),
    token_hash text not null check (length(token_hash) = 64),
    token_ciphertext text not null,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    unique (user_id, token_hash)
);

create index if not exists fcm_device_tokens_user_idx
    on public.fcm_device_tokens (user_id);

alter table public.fcm_device_tokens enable row level security;
revoke all on table public.fcm_device_tokens from public, anon, authenticated;
