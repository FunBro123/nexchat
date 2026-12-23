-- Push subscriptions are server-only capability credentials.
-- Clients never receive direct table access; authenticated requests are handled by Layero
-- after validating the Supabase access token.
create table if not exists public.push_subscriptions (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    platform text not null check (platform in ('web', 'android_unifiedpush')),
    endpoint_hash text not null check (length(endpoint_hash) = 64),
    endpoint_ciphertext text not null,
    p256dh_ciphertext text not null,
    auth_ciphertext text not null,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    last_success_at timestamptz,
    unique (user_id, platform, endpoint_hash)
);

create index if not exists push_subscriptions_user_platform_idx
    on public.push_subscriptions (user_id, platform);

alter table public.push_subscriptions enable row level security;
revoke all on table public.push_subscriptions from public, anon, authenticated;
