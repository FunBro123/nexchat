\set ON_ERROR_STOP on

-- Disposable PostgreSQL fixture. This is intentionally a minimal Supabase-compatible
-- schema; it contains no production data and is never pointed at the live project.
CREATE ROLE anon NOLOGIN;
CREATE ROLE authenticated NOLOGIN;
CREATE SCHEMA auth;
CREATE TABLE auth.users (id uuid PRIMARY KEY);
CREATE OR REPLACE FUNCTION auth.uid()
RETURNS uuid LANGUAGE sql STABLE
AS $$ SELECT nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;
GRANT USAGE ON SCHEMA auth TO authenticated;
GRANT EXECUTE ON FUNCTION auth.uid() TO authenticated;

CREATE TABLE public.chats (
  id uuid PRIMARY KEY,
  is_group boolean NOT NULL DEFAULT false,
  created_by uuid NOT NULL REFERENCES auth.users(id)
);
CREATE TABLE public.chat_members (
  chat_id uuid NOT NULL REFERENCES public.chats(id) ON DELETE CASCADE,
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  role text NOT NULL DEFAULT 'member' CHECK (role IN ('admin','member')),
  PRIMARY KEY (chat_id,user_id)
);
CREATE TABLE public.messages (
  id uuid PRIMARY KEY,
  chat_id uuid NOT NULL REFERENCES public.chats(id) ON DELETE CASCADE,
  sender_id uuid NOT NULL REFERENCES auth.users(id),
  body text NOT NULL CHECK (char_length(body) BETWEEN 1 AND 10000),
  message_type text NOT NULL DEFAULT 'text' CHECK (message_type IN ('text','image','video','file','audio')),
  created_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE public.messages ENABLE ROW LEVEL SECURITY;
CREATE POLICY fixture_messages_read ON public.messages
  FOR SELECT TO authenticated
  USING (EXISTS (SELECT 1 FROM public.chat_members cm WHERE cm.chat_id=messages.chat_id AND cm.user_id=auth.uid()));
CREATE POLICY fixture_messages_insert ON public.messages
  FOR INSERT TO authenticated
  WITH CHECK (sender_id=auth.uid() AND EXISTS (SELECT 1 FROM public.chat_members cm WHERE cm.chat_id=messages.chat_id AND cm.user_id=auth.uid()));
CREATE OR REPLACE FUNCTION public.is_chat_member(p_chat_id uuid)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path=''
AS $$ SELECT EXISTS (SELECT 1 FROM public.chat_members cm WHERE cm.chat_id=p_chat_id AND cm.user_id=auth.uid()) $$;
GRANT EXECUTE ON FUNCTION public.is_chat_member(uuid) TO authenticated;
GRANT SELECT, INSERT ON public.messages TO authenticated;
GRANT SELECT ON public.chats, public.chat_members TO authenticated;
GRANT USAGE ON SCHEMA public TO authenticated;

\ir ../migrations/0051_message_actions_and_drafts.sql
\ir ../migrations/0052_chat_organization.sql
\ir ../migrations/0053_polls.sql
\ir ../migrations/0054_message_hidden_for_users.sql
\ir ../migrations/0055_chat_notification_preferences.sql
\ir ../migrations/0056_push_subscriptions.sql
\ir ../migrations/0057_silent_messages.sql
\ir ../migrations/0059_telegram_topics_mentions_hashtags.sql

DO $push$ BEGIN
  IF NOT (SELECT relrowsecurity FROM pg_class WHERE oid='public.push_subscriptions'::regclass) THEN
    RAISE EXCEPTION 'push_subscriptions must have RLS enabled';
  END IF;
  IF has_table_privilege('authenticated','public.push_subscriptions','SELECT') OR
     has_table_privilege('authenticated','public.push_subscriptions','INSERT') OR
     has_table_privilege('anon','public.push_subscriptions','SELECT') THEN
    RAISE EXCEPTION 'client roles must not access push_subscriptions directly';
  END IF;
END $push$;

-- Seed two separate chats and three users.
INSERT INTO auth.users(id) VALUES
 ('00000000-0000-0000-0000-00000000000a'),
 ('00000000-0000-0000-0000-00000000000b'),
 ('00000000-0000-0000-0000-00000000000c');
INSERT INTO public.chats(id,is_group,created_by) VALUES
 ('10000000-0000-0000-0000-000000000001',true,'00000000-0000-0000-0000-00000000000a'),
 ('20000000-0000-0000-0000-000000000002',true,'00000000-0000-0000-0000-00000000000c'),
 ('30000000-0000-0000-0000-000000000003',false,'00000000-0000-0000-0000-00000000000a');
INSERT INTO public.chat_members(chat_id,user_id,role) VALUES
 ('10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-00000000000a','admin'),
 ('10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-00000000000b','member'),
 ('20000000-0000-0000-0000-000000000002','00000000-0000-0000-0000-00000000000c','admin'),
 ('20000000-0000-0000-0000-000000000002','00000000-0000-0000-0000-00000000000a','member'),
 ('30000000-0000-0000-0000-000000000003','00000000-0000-0000-0000-00000000000a','admin');
INSERT INTO public.messages(id,chat_id,sender_id,body,message_type,silent) VALUES
 ('a0000000-0000-0000-0000-000000000001','10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-00000000000a','hello','text',false),
 ('b0000000-0000-0000-0000-000000000002','10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-00000000000b','reply','text',true),
 ('c0000000-0000-0000-0000-000000000003','20000000-0000-0000-0000-000000000002','00000000-0000-0000-0000-00000000000c','private','text',false),
 ('d0000000-0000-0000-0000-000000000004','10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-00000000000a','{"question":"Favourite colour?","options":["Blue","Green"]}','poll',false);
-- Existing clients that omit the new column must keep normal notifications by default.
INSERT INTO public.messages(id,chat_id,sender_id,body,message_type)
VALUES ('e0000000-0000-0000-0000-000000000005','10000000-0000-0000-0000-000000000001',
  '00000000-0000-0000-0000-00000000000a','default delivery','text');

-- User A: edit own recent message; all new per-user rows remain scoped.
SET ROLE authenticated;
SELECT set_config('request.jwt.claim.sub','00000000-0000-0000-0000-00000000000a',false);
UPDATE public.messages SET body='edited by A' WHERE id='a0000000-0000-0000-0000-000000000001';
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.messages WHERE id='a0000000-0000-0000-0000-000000000001' AND edited_at IS NOT NULL AND body='edited by A') THEN
    RAISE EXCEPTION 'message edit/edited_at failed';
  END IF;
END $$;
INSERT INTO public.chat_pins(chat_id,message_id) VALUES ('10000000-0000-0000-0000-000000000001','a0000000-0000-0000-0000-000000000001');
INSERT INTO public.saved_messages(message_id) VALUES ('b0000000-0000-0000-0000-000000000002');
INSERT INTO public.chat_drafts(chat_id,body) VALUES ('10000000-0000-0000-0000-000000000001','draft A');
INSERT INTO public.chat_preferences(chat_id,is_archived,folder_name,notifications_enabled) VALUES ('10000000-0000-0000-0000-000000000001',true,'Work',false);
INSERT INTO public.poll_votes(poll_message_id,option_index) VALUES ('d0000000-0000-0000-0000-000000000004',1);
INSERT INTO public.message_hidden_for_users(user_id,message_id) VALUES (auth.uid(),'b0000000-0000-0000-0000-000000000002');
DO $$ BEGIN
  IF (SELECT count(*) FROM public.saved_messages) <> 1 THEN RAISE EXCEPTION 'A cannot read own saved message'; END IF;
  IF (SELECT count(*) FROM public.chat_drafts) <> 1 THEN RAISE EXCEPTION 'A cannot read own draft'; END IF;
  IF (SELECT count(*) FROM public.chat_preferences WHERE is_archived AND notifications_enabled=false) <> 1 THEN RAISE EXCEPTION 'A archive or notification preference missing'; END IF;
  IF (SELECT count(*) FROM public.poll_votes) <> 1 THEN RAISE EXCEPTION 'A poll vote missing'; END IF;
  IF (SELECT count(*) FROM public.message_hidden_for_users) <> 1 THEN RAISE EXCEPTION 'A hidden row missing'; END IF;
END $$;

-- Reply must stay in the same chat. A cross-chat reference must be rejected.
DO $$ BEGIN
  BEGIN
    INSERT INTO public.messages(id,chat_id,sender_id,body,reply_to_message_id)
    VALUES ('e0000000-0000-0000-0000-000000000005','10000000-0000-0000-0000-000000000001',
      auth.uid(),'bad cross-chat reply','c0000000-0000-0000-0000-000000000003');
    RAISE EXCEPTION 'cross-chat reply was accepted';
  EXCEPTION WHEN raise_exception THEN
    IF SQLERRM='cross-chat reply was accepted' THEN RAISE; END IF;
  END;
END $$;

-- User B cannot edit A's message or read A's private draft/saved/hidden preferences.
SELECT set_config('request.jwt.claim.sub','00000000-0000-0000-0000-00000000000b',false);
UPDATE public.messages SET body='unauthorized edit' WHERE id='a0000000-0000-0000-0000-000000000001';
DO $$ BEGIN
  IF (SELECT body FROM public.messages WHERE id='a0000000-0000-0000-0000-000000000001') <> 'edited by A' THEN
    RAISE EXCEPTION 'B changed A message';
  END IF;
  IF (SELECT count(*) FROM public.saved_messages) <> 0 THEN RAISE EXCEPTION 'B read A saved message'; END IF;
  IF (SELECT count(*) FROM public.chat_drafts) <> 0 THEN RAISE EXCEPTION 'B read A draft'; END IF;
  IF (SELECT count(*) FROM public.chat_preferences WHERE is_archived OR notifications_enabled=false) <> 0 THEN RAISE EXCEPTION 'B read A archive or notification preference'; END IF;
  UPDATE public.chat_preferences SET notifications_enabled=true WHERE chat_id='10000000-0000-0000-0000-000000000001';
  IF (SELECT count(*) FROM public.message_hidden_for_users) <> 0 THEN RAISE EXCEPTION 'B read A hide record'; END IF;
  IF (SELECT count(*) FROM public.chat_pins) <> 1 THEN RAISE EXCEPTION 'chat pin should be visible to chat members'; END IF;
  IF (SELECT count(*) FROM public.poll_votes) <> 1 THEN RAISE EXCEPTION 'poll vote should be visible to chat members'; END IF;
END $$;
INSERT INTO public.poll_votes(poll_message_id,option_index) VALUES ('d0000000-0000-0000-0000-000000000004',0);
DO $$ BEGIN
  BEGIN
    INSERT INTO public.poll_votes(poll_message_id,option_index) VALUES ('d0000000-0000-0000-0000-000000000004',9);
    RAISE EXCEPTION 'out-of-range poll option was accepted';
  EXCEPTION WHEN insufficient_privilege OR check_violation THEN NULL;
  END;
END $$;

-- User A's notification preference must remain unchanged after B's attempted update.
SELECT set_config('request.jwt.claim.sub','00000000-0000-0000-0000-00000000000a',false);
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.chat_preferences WHERE chat_id='10000000-0000-0000-0000-000000000001' AND notifications_enabled=false) THEN
    RAISE EXCEPTION 'B changed A notification preference';
  END IF;
END $$;

-- Topics, mentions and hashtag index are scoped to chat membership.
SELECT set_config('request.jwt.claim.sub','00000000-0000-0000-0000-00000000000a',false);
INSERT INTO public.group_topics(id,chat_id,name,created_by)
VALUES ('90000000-0000-0000-0000-000000000009','10000000-0000-0000-0000-000000000001','Обсуждения','00000000-0000-0000-0000-00000000000a');
DO $dm_topic$ BEGIN
  BEGIN
    INSERT INTO public.group_topics(chat_id,name,created_by)
    VALUES ('30000000-0000-0000-0000-000000000003','DM topic',auth.uid());
    RAISE EXCEPTION 'topic was created in a direct message';
  EXCEPTION WHEN insufficient_privilege THEN NULL;
  END;
END $dm_topic$;
INSERT INTO public.messages(id,chat_id,sender_id,body,message_type,topic_id)
VALUES ('90000000-0000-0000-0000-000000000010','10000000-0000-0000-0000-000000000001',
 '00000000-0000-0000-0000-00000000000a','План #NEXCHAT #release','text',
 '90000000-0000-0000-0000-000000000009');
INSERT INTO public.message_mentions(message_id,chat_id,mentioned_user_id,created_by)
VALUES ('90000000-0000-0000-0000-000000000010','10000000-0000-0000-0000-000000000001',
 '00000000-0000-0000-0000-00000000000b','00000000-0000-0000-0000-00000000000a');
-- A member of both chats must not be able to attach a message from chat 1 to chat 2.
DO $cross_chat_mention$ BEGIN
  BEGIN
    INSERT INTO public.message_mentions(message_id,chat_id,mentioned_user_id,created_by)
    VALUES ('90000000-0000-0000-0000-000000000010','20000000-0000-0000-0000-000000000002',
      '00000000-0000-0000-0000-00000000000c',auth.uid());
    RAISE EXCEPTION 'cross-chat mention row was accepted';
  EXCEPTION WHEN insufficient_privilege THEN NULL;
  END;
END $cross_chat_mention$;
DO $topics$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.message_hashtags WHERE message_id='90000000-0000-0000-0000-000000000010' AND tag='nexchat')
     OR NOT EXISTS (SELECT 1 FROM public.message_hashtags WHERE message_id='90000000-0000-0000-0000-000000000010' AND tag='release') THEN
    RAISE EXCEPTION 'hashtag trigger did not index message tags';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.messages WHERE id='90000000-0000-0000-0000-000000000010' AND topic_id='90000000-0000-0000-0000-000000000009') THEN
    RAISE EXCEPTION 'message topic was not persisted';
  END IF;
END $topics$;
SELECT set_config('request.jwt.claim.sub','00000000-0000-0000-0000-00000000000b',false);
DO $mention_member$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.message_mentions WHERE message_id='90000000-0000-0000-0000-000000000010' AND mentioned_user_id=auth.uid()) THEN
    RAISE EXCEPTION 'mentioned chat member cannot read mention record';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.group_topics WHERE id='90000000-0000-0000-0000-000000000009') THEN
    RAISE EXCEPTION 'group member cannot read group topics';
  END IF;
END $mention_member$;

-- Regular member B cannot create, rename or delete group topics.
SELECT set_config('request.jwt.claim.sub','00000000-0000-0000-0000-00000000000b',false);
DO $topic_member_admin$ BEGIN
  BEGIN
    INSERT INTO public.group_topics(chat_id,name,created_by)
    VALUES ('10000000-0000-0000-0000-000000000001','Member-created','00000000-0000-0000-0000-00000000000b');
    RAISE EXCEPTION 'regular member created a group topic';
  EXCEPTION WHEN insufficient_privilege THEN NULL;
  END;
  BEGIN
    UPDATE public.group_topics SET name='Member-renamed'
    WHERE id='90000000-0000-0000-0000-000000000009';
    IF FOUND THEN RAISE EXCEPTION 'regular member renamed a group topic'; END IF;
  END;
  BEGIN
    DELETE FROM public.group_topics WHERE id='90000000-0000-0000-0000-000000000009';
    IF FOUND THEN RAISE EXCEPTION 'regular member deleted a group topic'; END IF;
  END;
END $topic_member_admin$;

-- Editing a message refreshes its hashtag index; deleting it clears the index.
SELECT set_config('request.jwt.claim.sub','00000000-0000-0000-0000-00000000000a',false);
UPDATE public.messages SET body='Edited #updatedtag' WHERE id='90000000-0000-0000-0000-000000000010';
DO $hashtag_edit$ BEGIN
  IF EXISTS (SELECT 1 FROM public.message_hashtags WHERE message_id='90000000-0000-0000-0000-000000000010' AND tag IN ('nexchat','release')) THEN
    RAISE EXCEPTION 'old hashtag index remained after message edit';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.message_hashtags WHERE message_id='90000000-0000-0000-0000-000000000010' AND tag='updatedtag') THEN
    RAISE EXCEPTION 'hashtag index was not refreshed after message edit';
  END IF;
END $hashtag_edit$;
RESET ROLE;
DELETE FROM public.messages WHERE id='90000000-0000-0000-0000-000000000010';
DO $hashtag_delete$ BEGIN
  IF EXISTS (SELECT 1 FROM public.message_hashtags WHERE message_id='90000000-0000-0000-0000-000000000010') THEN
    RAISE EXCEPTION 'hashtag index remained after message deletion';
  END IF;
END $hashtag_delete$;

-- User C is not a member of chat 1: every new chat-scoped surface must be invisible.
SET ROLE authenticated;
SELECT set_config('request.jwt.claim.sub','00000000-0000-0000-0000-00000000000c',false);
DO $ BEGIN
  IF (SELECT count(*) FROM public.chat_pins) <> 0 THEN RAISE EXCEPTION 'C read another chat pins'; END IF;
  IF (SELECT count(*) FROM public.poll_votes) <> 0 THEN RAISE EXCEPTION 'C read another chat votes'; END IF;
  IF (SELECT count(*) FROM public.chat_preferences) <> 0 THEN RAISE EXCEPTION 'C read another chat preferences'; END IF;
  IF (SELECT count(*) FROM public.chat_drafts) <> 0 THEN RAISE EXCEPTION 'C read another chat drafts'; END IF;
  IF (SELECT count(*) FROM public.saved_messages) <> 0 THEN RAISE EXCEPTION 'C read another chat saved messages'; END IF;
  IF (SELECT count(*) FROM public.message_hidden_for_users) <> 0 THEN RAISE EXCEPTION 'C read another chat hide rows'; END IF;
  IF (SELECT count(*) FROM public.group_topics) <> 0 THEN RAISE EXCEPTION 'C read another chat group topics'; END IF;
  IF (SELECT count(*) FROM public.message_mentions) <> 0 THEN RAISE EXCEPTION 'C read another chat message mentions'; END IF;
  IF (SELECT count(*) FROM public.message_hashtags) <> 0 THEN RAISE EXCEPTION 'C read another chat hashtag index'; END IF;
END $;

RESET ROLE;
DO $silent$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.messages WHERE id='b0000000-0000-0000-0000-000000000002' AND silent=true) THEN
    RAISE EXCEPTION 'silent message flag was not persisted';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.messages WHERE id='e0000000-0000-0000-0000-000000000005' AND silent=false) THEN
    RAISE EXCEPTION 'existing message did not default to normal delivery';
  END IF;
END $silent$;
SELECT 'PASS: migrations 0051-0057 applied and RLS/ownership regression checks passed' AS result;
