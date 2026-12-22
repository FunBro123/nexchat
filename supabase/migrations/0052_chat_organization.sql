-- Per-user chat archive and folders. Preferences never affect other members.
create table if not exists public.chat_preferences (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  chat_id uuid not null references public.chats(id) on delete cascade,
  is_archived boolean not null default false,
  folder_name text null check (folder_name is null or char_length(btrim(folder_name)) between 1 and 32),
  updated_at timestamptz not null default now(),
  primary key (user_id, chat_id)
);
create index if not exists chat_preferences_user_archive_idx on public.chat_preferences(user_id, is_archived, updated_at desc);
create index if not exists chat_preferences_user_folder_idx on public.chat_preferences(user_id, folder_name) where folder_name is not null;
alter table public.chat_preferences enable row level security;
drop policy if exists chat_preferences_select_own_member on public.chat_preferences;
create policy chat_preferences_select_own_member on public.chat_preferences for select to authenticated
using (user_id = (select auth.uid()) and public.is_chat_member(chat_id));
drop policy if exists chat_preferences_insert_own_member on public.chat_preferences;
create policy chat_preferences_insert_own_member on public.chat_preferences for insert to authenticated
with check (user_id = (select auth.uid()) and public.is_chat_member(chat_id));
drop policy if exists chat_preferences_update_own_member on public.chat_preferences;
create policy chat_preferences_update_own_member on public.chat_preferences for update to authenticated
using (user_id = (select auth.uid()) and public.is_chat_member(chat_id))
with check (user_id = (select auth.uid()) and public.is_chat_member(chat_id));
create or replace function public.set_chat_preference_updated_at()
returns trigger language plpgsql set search_path = '' as $$
begin new.updated_at := now(); return new; end;
$$;
drop trigger if exists chat_preferences_set_updated_at on public.chat_preferences;
create trigger chat_preferences_set_updated_at before update on public.chat_preferences
for each row execute function public.set_chat_preference_updated_at();
revoke all on public.chat_preferences from public, anon;
grant select, insert on public.chat_preferences to authenticated;
revoke update on public.chat_preferences from authenticated;
grant update (is_archived, folder_name) on public.chat_preferences to authenticated;
