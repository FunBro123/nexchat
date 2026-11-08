-- NEXCHAT initial schema for Supabase.
-- Apply in the Supabase SQL Editor after creating a project.
create extension if not exists pgcrypto;

create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  display_name text not null default 'Пользователь' check (char_length(display_name) between 1 and 40),
  avatar_path text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.chats (
  id uuid primary key default gen_random_uuid(),
  title text,
  is_group boolean not null default false,
  created_by uuid not null references auth.users(id),
  created_at timestamptz not null default now(),
  check ((is_group and title is not null) or (not is_group))
);

create table if not exists public.chat_members (
  chat_id uuid not null references public.chats(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  joined_at timestamptz not null default now(),
  primary key (chat_id, user_id)
);

create table if not exists public.messages (
  id uuid primary key default gen_random_uuid(),
  chat_id uuid not null references public.chats(id) on delete cascade,
  sender_id uuid not null references auth.users(id),
  body text not null check (char_length(body) between 1 and 10000),
  message_type text not null default 'text' check (message_type in ('text','image','file','audio')),
  attachment_path text,
  created_at timestamptz not null default now()
);

create index if not exists chat_members_user_id_idx on public.chat_members(user_id);
create index if not exists messages_chat_created_idx on public.messages(chat_id, created_at desc);

alter table public.profiles enable row level security;
alter table public.chats enable row level security;
alter table public.chat_members enable row level security;
alter table public.messages enable row level security;

create policy "Profiles visible to signed-in members"
on public.profiles for select to authenticated
using (true);

create policy "Users create own profile"
on public.profiles for insert to authenticated
with check (auth.uid() = id);

create policy "Users update own profile"
on public.profiles for update to authenticated
using (auth.uid() = id)
with check (auth.uid() = id);

create policy "Members can read their chats"
on public.chats for select to authenticated
using (exists (
  select 1 from public.chat_members cm
  where cm.chat_id = chats.id and cm.user_id = auth.uid()
));

create policy "Authenticated users can create chats"
on public.chats for insert to authenticated
with check (created_by = auth.uid());

create policy "Members can read membership"
on public.chat_members for select to authenticated
using (exists (
  select 1 from public.chat_members mine
  where mine.chat_id = chat_members.chat_id and mine.user_id = auth.uid()
));

create policy "Chat creator can add initial members"
on public.chat_members for insert to authenticated
with check (exists (
  select 1 from public.chats c
  where c.id = chat_members.chat_id and c.created_by = auth.uid()
));

create policy "Members can read messages"
on public.messages for select to authenticated
using (exists (
  select 1 from public.chat_members cm
  where cm.chat_id = messages.chat_id and cm.user_id = auth.uid()
));

create policy "Members can send as themselves"
on public.messages for insert to authenticated
with check (
  sender_id = auth.uid()
  and exists (
    select 1 from public.chat_members cm
    where cm.chat_id = messages.chat_id and cm.user_id = auth.uid()
  )
);

-- Deliberately no client-side update/delete policies for messages.
