-- Cross-platform single-choice polls. Poll payload lives in messages.body JSON.
alter table public.messages drop constraint if exists messages_message_type_check;
alter table public.messages add constraint messages_message_type_check
  check (message_type in ('text','image','video','file','audio','poll'));

create or replace function public.validate_poll_message()
returns trigger language plpgsql set search_path = '' as $$
declare payload jsonb; option_count integer;
begin
  if new.message_type <> 'poll' then return new; end if;
  begin payload := new.body::jsonb;
  exception when others then raise exception 'Poll body must be valid JSON'; end;
  if jsonb_typeof(payload) is distinct from 'object'
     or jsonb_typeof(payload->'question') is distinct from 'string'
     or char_length(btrim(payload->>'question')) not between 2 and 300
     or jsonb_typeof(payload->'options') is distinct from 'array' then
    raise exception 'Poll question or options are invalid';
  end if;
  option_count := jsonb_array_length(payload->'options');
  if option_count < 2 or option_count > 10 then raise exception 'Poll must have 2 to 10 options'; end if;
  if exists (
    select 1 from jsonb_array_elements(payload->'options') as item(value)
    where jsonb_typeof(value) <> 'string' or char_length(btrim(value #>> '{}')) not between 1 and 120
  ) then raise exception 'Poll options must be non-empty strings up to 120 characters'; end if;
  if (select count(distinct lower(btrim(value #>> '{}'))) from jsonb_array_elements(payload->'options') as item(value)) <> option_count then
    raise exception 'Poll options must be unique';
  end if;
  return new;
end;
$$;
drop trigger if exists messages_validate_poll on public.messages;
create trigger messages_validate_poll before insert or update of body, message_type
on public.messages for each row execute function public.validate_poll_message();
revoke all on function public.validate_poll_message() from public, anon, authenticated;

create table if not exists public.poll_votes (
  poll_message_id uuid not null references public.messages(id) on delete cascade,
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  option_index integer not null check (option_index between 0 and 9),
  updated_at timestamptz not null default now(),
  primary key (poll_message_id, user_id)
);
create index if not exists poll_votes_message_option_idx on public.poll_votes(poll_message_id, option_index);
alter table public.poll_votes enable row level security;

drop policy if exists poll_votes_select_chat_members on public.poll_votes;
create policy poll_votes_select_chat_members on public.poll_votes for select to authenticated
using (exists (
  select 1 from public.messages m where m.id = poll_message_id
    and m.message_type = 'poll' and public.is_chat_member(m.chat_id)
));
drop policy if exists poll_votes_insert_own_chat_members on public.poll_votes;
create policy poll_votes_insert_own_chat_members on public.poll_votes for insert to authenticated
with check (
  user_id = (select auth.uid())
  and exists (
    select 1 from public.messages m where m.id = poll_message_id
      and m.message_type = 'poll' and public.is_chat_member(m.chat_id)
      and option_index >= 0 and option_index < jsonb_array_length((m.body::jsonb)->'options')
  )
);
drop policy if exists poll_votes_update_own_chat_members on public.poll_votes;
create policy poll_votes_update_own_chat_members on public.poll_votes for update to authenticated
using (user_id = (select auth.uid()) and exists (
  select 1 from public.messages m where m.id = poll_message_id
    and m.message_type = 'poll' and public.is_chat_member(m.chat_id)
))
with check (
  user_id = (select auth.uid())
  and exists (
    select 1 from public.messages m where m.id = poll_message_id
      and m.message_type = 'poll' and public.is_chat_member(m.chat_id)
      and option_index >= 0 and option_index < jsonb_array_length((m.body::jsonb)->'options')
  )
);
grant select, insert on public.poll_votes to authenticated;
grant update (option_index, updated_at) on public.poll_votes to authenticated;

create or replace function public.set_poll_vote_updated_at()
returns trigger language plpgsql set search_path = '' as $$
begin new.updated_at := now(); return new; end;
$$;
drop trigger if exists poll_votes_set_updated_at on public.poll_votes;
create trigger poll_votes_set_updated_at before update on public.poll_votes
for each row execute function public.set_poll_vote_updated_at();
revoke all on function public.set_poll_vote_updated_at() from public, anon, authenticated;
