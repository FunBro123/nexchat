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
 ('20000000-0000-0000-0000-000000000002',true,'00000000-0000-0000-0000-00000000000c');
INSERT INTO public.chat_members(chat_id,user_id,role) VALUES
 ('10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-00000000000a','admin'),
 ('10000000-0000-0000-0000-000000000001','00000000-0000-0000-0000-00000000000b','member'),
 ('20000000-0000-0000-0000-000000000002','00000000-0000-0000-0000-00000000000c','admin');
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

-- User C is not a member of chat 1: every new chat-scoped surface must be invisible.
SELECT set_config('request.jwt.claim.sub','00000000-0000-0000-0000-00000000000c',false);
DO $$ BEGIN
  IF (SELECT count(*) FROM public.chat_pins) <> 0 THEN RAISE EXCEPTION 'C read another chat pins'; END IF;
  IF (SELECT count(*) FROM public.poll_votes) <> 0 THEN RAISE EXCEPTION 'C read another chat votes'; END IF;
  IF (SELECT count(*) FROM public.chat_preferences) <> 0 THEN RAISE EXCEPTION 'C read another chat preferences'; END IF;
  IF (SELECT count(*) FROM public.chat_drafts) <> 0 THEN RAISE EXCEPTION 'C read another chat drafts'; END IF;
  IF (SELECT count(*) FROM public.saved_messages) <> 0 THEN RAISE EXCEPTION 'C read another chat saved messages'; END IF;
  IF (SELECT count(*) FROM public.message_hidden_for_users) <> 0 THEN RAISE EXCEPTION 'C read another chat hide rows'; END IF;
END $$;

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


-- Community creation RPC fixture and two-user RLS acceptance.
CREATE TABLE public.communities (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  owner_id uuid NOT NULL REFERENCES auth.users(id),
  name text NOT NULL,
  description text NOT NULL DEFAULT '',
  visibility text NOT NULL DEFAULT 'public',
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE public.community_members (
  community_id uuid NOT NULL REFERENCES public.communities(id) ON DELETE CASCADE,
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  role text NOT NULL DEFAULT 'member',
  joined_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (community_id,user_id)
);
CREATE TABLE public.community_channels (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  community_id uuid NOT NULL REFERENCES public.communities(id) ON DELETE CASCADE,
  name text NOT NULL,
  description text NOT NULL DEFAULT '',
  is_announcement boolean NOT NULL DEFAULT false,
  created_by uuid NOT NULL REFERENCES auth.users(id),
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE SCHEMA private;
CREATE OR REPLACE FUNCTION private.can_join_community(p_community_id uuid)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path=''
AS $$ SELECT EXISTS (
  SELECT 1 FROM public.communities c
  WHERE c.id=p_community_id AND (c.visibility='public' OR c.owner_id=auth.uid())
) $$;
CREATE OR REPLACE FUNCTION public.is_community_owner(p_community_id uuid)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path=''
AS $$ SELECT EXISTS (
  SELECT 1 FROM public.communities c
  WHERE c.id=p_community_id AND c.owner_id=auth.uid()
) $$;
CREATE OR REPLACE FUNCTION public.is_community_admin(p_community_id uuid)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path=''
AS $$ SELECT EXISTS (
  SELECT 1 FROM public.community_members cm
  WHERE cm.community_id=p_community_id AND cm.user_id=auth.uid() AND cm.role IN ('owner','admin')
) $$;
CREATE OR REPLACE FUNCTION public.is_community_public(p_community_id uuid)
RETURNS boolean LANGUAGE sql STABLE SECURITY DEFINER SET search_path=''
AS $$ SELECT EXISTS (
  SELECT 1 FROM public.communities c
  WHERE c.id=p_community_id AND c.visibility='public'
) $$;
GRANT USAGE ON SCHEMA private TO authenticated;
GRANT EXECUTE ON FUNCTION private.can_join_community(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.is_community_owner(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.is_community_admin(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.is_community_public(uuid) TO authenticated;
GRANT SELECT, INSERT ON public.communities, public.community_members, public.community_channels TO authenticated;
ALTER TABLE public.communities ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.community_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.community_channels ENABLE ROW LEVEL SECURITY;
CREATE POLICY "Users create own communities" ON public.communities
  FOR INSERT TO authenticated WITH CHECK (owner_id=auth.uid());
CREATE POLICY "Visible communities" ON public.communities
  FOR SELECT TO authenticated USING (
    visibility='public' OR owner_id=auth.uid() OR public.is_community_admin(id)
  );
CREATE POLICY "Join public communities or own community" ON public.community_members
  FOR INSERT TO authenticated WITH CHECK (
    user_id=auth.uid() AND private.can_join_community(community_id)
    AND (role='member' OR (role='owner' AND public.is_community_owner(community_id)))
  );
CREATE POLICY "Visible community memberships" ON public.community_members
  FOR SELECT TO authenticated USING (
    user_id=auth.uid() OR public.is_community_admin(community_id) OR public.is_community_public(community_id)
  );
CREATE POLICY "Visible community channels" ON public.community_channels
  FOR SELECT TO authenticated USING (
    EXISTS (
      SELECT 1 FROM public.communities c
      WHERE c.id=community_channels.community_id
        AND (c.visibility='public' OR EXISTS (
          SELECT 1 FROM public.community_members cm
          WHERE cm.community_id=c.id AND cm.user_id=auth.uid()
        ))
    )
  );
CREATE POLICY "Members create channels" ON public.community_channels
  FOR INSERT TO authenticated WITH CHECK (
    created_by=auth.uid() AND EXISTS (
      SELECT 1 FROM public.community_members cm
      WHERE cm.community_id=community_channels.community_id
        AND cm.user_id=auth.uid() AND cm.role IN ('owner','admin')
    )
  );

\ir ../migrations/0060_atomic_community_creation.sql

SET ROLE authenticated;
SELECT set_config('request.jwt.claim.sub','00000000-0000-0000-0000-00000000000a',false);
SELECT set_config('test.community_a_id',public.create_community('Community A','A description','public')::text,false);
DO $$ BEGIN
  IF (SELECT count(*) FROM public.communities WHERE id=current_setting('test.community_a_id')::uuid AND owner_id=auth.uid()) <> 1 THEN
    RAISE EXCEPTION 'community A was not created for authenticated owner';
  END IF;
  IF (SELECT count(*) FROM public.community_members WHERE community_id=current_setting('test.community_a_id')::uuid AND user_id=auth.uid() AND role='owner') <> 1 THEN
    RAISE EXCEPTION 'community owner membership missing';
  END IF;
  IF (SELECT count(*) FROM public.community_channels WHERE community_id=current_setting('test.community_a_id')::uuid AND name='общий' AND created_by=auth.uid()) <> 1 THEN
    RAISE EXCEPTION 'default channel missing';
  END IF;
END $$;

SELECT set_config('request.jwt.claim.sub','00000000-0000-0000-0000-00000000000b',false);
SELECT set_config('test.community_b_id',public.create_community('Community B','Private description','private')::text,false);
DO $$ BEGIN
  IF (SELECT count(*) FROM public.communities WHERE id=current_setting('test.community_b_id')::uuid AND owner_id=auth.uid() AND visibility='private') <> 1 THEN
    RAISE EXCEPTION 'community B was not created as private for user B';
  END IF;
  IF (SELECT count(*) FROM public.community_members WHERE community_id=current_setting('test.community_b_id')::uuid AND user_id=auth.uid() AND role='owner') <> 1 THEN
    RAISE EXCEPTION 'community B owner membership missing';
  END IF;
  IF (SELECT count(*) FROM public.community_channels WHERE community_id=current_setting('test.community_b_id')::uuid) <> 1 THEN
    RAISE EXCEPTION 'community B default channel missing';
  END IF;
END $$;
DO $$ BEGIN
  BEGIN
    PERFORM public.create_community('x','','public');
    RAISE EXCEPTION 'short community name was accepted';
  EXCEPTION
    WHEN SQLSTATE '22023' THEN NULL;
    WHEN raise_exception THEN
      IF SQLERRM='short community name was accepted' THEN RAISE; END IF;
  END;
  BEGIN
    PERFORM public.create_community(repeat('x',61),'','public');
    RAISE EXCEPTION 'long community name was accepted';
  EXCEPTION
    WHEN SQLSTATE '22023' THEN NULL;
    WHEN raise_exception THEN
      IF SQLERRM='long community name was accepted' THEN RAISE; END IF;
  END;
END $$;
RESET ROLE;

DO $$ BEGIN
  IF has_function_privilege('anon','public.create_community(text,text,text)','EXECUTE') THEN
    RAISE EXCEPTION 'anon must not execute community creation RPC';
  END IF;
END $$;
SELECT 'PASS: atomic community creation, owner membership, default channel, visibility and input validation' AS result;
