-- Telegram parity bundle: group topics, explicit mentions and indexed hashtags.
-- Additive migration. Apply only after review; never expose message metadata outside chat membership.

create table if not exists public.group_topics (
  id uuid primary key default gen_random_uuid(),
  chat_id uuid not null references public.chats(id) on delete cascade,
  name text not null check (char_length(btrim(name)) between 1 and 64),
  icon text not null default '💬' check (char_length(icon) <= 8),
  created_by uuid not null default auth.uid() references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  unique (chat_id, id)
);
create unique index if not exists group_topics_chat_name_lower_uidx
  on public.group_topics(chat_id, lower(name));
create index if not exists group_topics_chat_created_idx on public.group_topics(chat_id, created_at);

alter table public.messages add column if not exists topic_id uuid;
alter table public.messages
  add constraint messages_topic_same_chat_fk
  foreign key (chat_id, topic_id) references public.group_topics(chat_id, id)
  on delete set null (topic_id);

alter table public.group_topics enable row level security;
drop policy if exists group_topics_select_members on public.group_topics;
create policy group_topics_select_members on public.group_topics
  for select to authenticated using (public.is_chat_member(chat_id));
drop policy if exists group_topics_admin_insert on public.group_topics;
create policy group_topics_admin_insert on public.group_topics
  for insert to authenticated with check (
    created_by = (select auth.uid())
    and exists (
      select 1 from public.chats c
      join public.chat_members cm on cm.chat_id = c.id
      where c.id = group_topics.chat_id and c.is_group
        and cm.user_id = (select auth.uid()) and cm.role = 'admin'
    )
  );
drop policy if exists group_topics_admin_update on public.group_topics;
create policy group_topics_admin_update on public.group_topics
  for update to authenticated using (
    exists (select 1 from public.chat_members cm where cm.chat_id = group_topics.chat_id
      and cm.user_id = (select auth.uid()) and cm.role = 'admin')
  ) with check (
    exists (select 1 from public.chat_members cm where cm.chat_id = group_topics.chat_id
      and cm.user_id = (select auth.uid()) and cm.role = 'admin')
  );
drop policy if exists group_topics_admin_delete on public.group_topics;
create policy group_topics_admin_delete on public.group_topics
  for delete to authenticated using (
    exists (select 1 from public.chat_members cm where cm.chat_id = group_topics.chat_id
      and cm.user_id = (select auth.uid()) and cm.role = 'admin')
  );
grant select, insert, update, delete on public.group_topics to authenticated;

create table if not exists public.message_mentions (
  message_id uuid not null references public.messages(id) on delete cascade,
  chat_id uuid not null references public.chats(id) on delete cascade,
  mentioned_user_id uuid not null references auth.users(id) on delete cascade,
  created_by uuid not null default auth.uid() references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (message_id, mentioned_user_id)
);
create index if not exists message_mentions_user_created_idx
  on public.message_mentions(mentioned_user_id, created_at desc);
alter table public.message_mentions enable row level security;
drop policy if exists message_mentions_select_chat_members on public.message_mentions;
create policy message_mentions_select_chat_members on public.message_mentions
  for select to authenticated using (public.is_chat_member(chat_id));
drop policy if exists message_mentions_insert_sender on public.message_mentions;
create policy message_mentions_insert_sender on public.message_mentions
  for insert to authenticated with check (
    created_by = (select auth.uid())
    and exists (
      select 1 from public.messages m
      where m.id = message_mentions.message_id
        and m.chat_id = message_mentions.chat_id
        and m.sender_id = (select auth.uid())
    )
    and public.is_chat_member(chat_id)
    and exists (
      select 1 from public.chat_members cm
      where cm.chat_id = message_mentions.chat_id
        and cm.user_id = message_mentions.mentioned_user_id
    )
  );
grant select, insert on public.message_mentions to authenticated;

create table if not exists public.message_hashtags (
  message_id uuid not null references public.messages(id) on delete cascade,
  chat_id uuid not null references public.chats(id) on delete cascade,
  tag text not null check (tag ~ '^[[:alnum:]_]{1,64}$'),
  created_at timestamptz not null default now(),
  primary key (message_id, tag)
);
create index if not exists message_hashtags_chat_tag_idx
  on public.message_hashtags(chat_id, tag, created_at desc);
alter table public.message_hashtags enable row level security;
drop policy if exists message_hashtags_select_members on public.message_hashtags;
create policy message_hashtags_select_members on public.message_hashtags
  for select to authenticated using (public.is_chat_member(chat_id));
grant select on public.message_hashtags to authenticated;

create or replace function public.index_message_hashtags()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  delete from public.message_hashtags where message_id = new.id;
  if new.message_type = 'text' and new.body is not null then
    insert into public.message_hashtags(message_id, chat_id, tag)
    select new.id, new.chat_id, lower(captures[2])
    from regexp_matches(new.body, '(^|[^[:alnum:]_])#([[:alnum:]_]{1,64})', 'g') as captures
    on conflict (message_id, tag) do nothing;
  end if;
  return new;
end;
$$;
drop trigger if exists messages_index_hashtags on public.messages;
create trigger messages_index_hashtags
after insert or update of body, chat_id, message_type on public.messages
for each row execute function public.index_message_hashtags();
revoke all on function public.index_message_hashtags() from public, anon, authenticated;

-- Validate topic assignment at the database boundary, including REST clients.
create or replace function public.validate_message_topic()
returns trigger language plpgsql set search_path = '' as $$
declare is_group_chat boolean;
begin
  if new.topic_id is null then return new; end if;
  select c.is_group into is_group_chat from public.chats c where c.id = new.chat_id;
  if coalesce(is_group_chat, false) is not true then
    raise exception 'Topics are available only in group chats';
  end if;
  if not exists (select 1 from public.group_topics t
    where t.id = new.topic_id and t.chat_id = new.chat_id) then
    raise exception 'Topic does not belong to this chat';
  end if;
  if not public.is_chat_member(new.chat_id) then
    raise exception 'Chat membership required';
  end if;
  return new;
end;
$$;
drop trigger if exists messages_validate_topic on public.messages;
create trigger messages_validate_topic
before insert or update of topic_id, chat_id on public.messages
for each row execute function public.validate_message_topic();
revoke all on function public.validate_message_topic() from public, anon, authenticated;
