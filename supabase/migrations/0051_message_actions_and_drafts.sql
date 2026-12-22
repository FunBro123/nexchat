-- Telegram-style message actions foundation: edit, reply, forward, pin, save and drafts.
-- Additive only. This migration is reviewed by CI and is NOT applied to production automatically.

ALTER TABLE public.messages
  ADD COLUMN IF NOT EXISTS edited_at timestamptz,
  ADD COLUMN IF NOT EXISTS reply_to_message_id uuid REFERENCES public.messages(id) ON DELETE SET NULL,
  ADD COLUMN IF NOT EXISTS forwarded_from_message_id uuid REFERENCES public.messages(id) ON DELETE SET NULL;

CREATE OR REPLACE FUNCTION public.set_message_edited_at()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
  IF NEW.body IS DISTINCT FROM OLD.body THEN
    NEW.edited_at := now();
  END IF;
  RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS messages_set_edited_at ON public.messages;
CREATE TRIGGER messages_set_edited_at
BEFORE UPDATE OF body ON public.messages
FOR EACH ROW EXECUTE FUNCTION public.set_message_edited_at();

-- Editing is limited to the original sender and a 48-hour window.
-- Column-level grants prevent changing sender/chat/attachment identity.
DROP POLICY IF EXISTS messages_update_own_recent ON public.messages;
CREATE POLICY messages_update_own_recent
ON public.messages
FOR UPDATE
TO authenticated
USING (
  sender_id = (SELECT auth.uid())
  AND created_at >= now() - interval '48 hours'
  AND public.is_chat_member(chat_id)
)
WITH CHECK (
  sender_id = (SELECT auth.uid())
  AND created_at >= now() - interval '48 hours'
  AND public.is_chat_member(chat_id)
  AND length(btrim(body)) BETWEEN 1 AND 10000
);

REVOKE UPDATE ON TABLE public.messages FROM PUBLIC, anon, authenticated;
GRANT UPDATE (body) ON TABLE public.messages TO authenticated;

CREATE TABLE IF NOT EXISTS public.chat_pins (
  chat_id uuid NOT NULL REFERENCES public.chats(id) ON DELETE CASCADE,
  message_id uuid NOT NULL REFERENCES public.messages(id) ON DELETE CASCADE,
  pinned_by uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (chat_id, message_id)
);
ALTER TABLE public.chat_pins ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS chat_pins_select_members ON public.chat_pins;
CREATE POLICY chat_pins_select_members ON public.chat_pins
  FOR SELECT TO authenticated
  USING (public.is_chat_member(chat_id));
DROP POLICY IF EXISTS chat_pins_insert_members ON public.chat_pins;
CREATE POLICY chat_pins_insert_members ON public.chat_pins
  FOR INSERT TO authenticated
  WITH CHECK (
    pinned_by = (SELECT auth.uid())
    AND public.is_chat_member(chat_id)
    AND EXISTS (SELECT 1 FROM public.messages m WHERE m.id = message_id AND m.chat_id = chat_pins.chat_id)
  );
DROP POLICY IF EXISTS chat_pins_delete_own ON public.chat_pins;
CREATE POLICY chat_pins_delete_own ON public.chat_pins
  FOR DELETE TO authenticated
  USING (pinned_by = (SELECT auth.uid()) AND public.is_chat_member(chat_id));
GRANT SELECT, INSERT, DELETE ON public.chat_pins TO authenticated;

CREATE TABLE IF NOT EXISTS public.saved_messages (
  user_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE CASCADE,
  message_id uuid NOT NULL REFERENCES public.messages(id) ON DELETE CASCADE,
  saved_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, message_id)
);
ALTER TABLE public.saved_messages ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS saved_messages_select_own ON public.saved_messages;
CREATE POLICY saved_messages_select_own ON public.saved_messages
  FOR SELECT TO authenticated USING (user_id = (SELECT auth.uid()));
DROP POLICY IF EXISTS saved_messages_insert_own ON public.saved_messages;
CREATE POLICY saved_messages_insert_own ON public.saved_messages
  FOR INSERT TO authenticated
  WITH CHECK (
    user_id = (SELECT auth.uid())
    AND EXISTS (
      SELECT 1 FROM public.messages m
      WHERE m.id = message_id AND public.is_chat_member(m.chat_id)
    )
  );
DROP POLICY IF EXISTS saved_messages_delete_own ON public.saved_messages;
CREATE POLICY saved_messages_delete_own ON public.saved_messages
  FOR DELETE TO authenticated USING (user_id = (SELECT auth.uid()));
GRANT SELECT, INSERT, DELETE ON public.saved_messages TO authenticated;

CREATE TABLE IF NOT EXISTS public.chat_drafts (
  chat_id uuid NOT NULL REFERENCES public.chats(id) ON DELETE CASCADE,
  user_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE CASCADE,
  body text NOT NULL DEFAULT '',
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (chat_id, user_id),
  CHECK (length(body) <= 10000)
);
ALTER TABLE public.chat_drafts ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS chat_drafts_select_own ON public.chat_drafts;
CREATE POLICY chat_drafts_select_own ON public.chat_drafts
  FOR SELECT TO authenticated
  USING (user_id = (SELECT auth.uid()) AND public.is_chat_member(chat_id));
DROP POLICY IF EXISTS chat_drafts_insert_own ON public.chat_drafts;
CREATE POLICY chat_drafts_insert_own ON public.chat_drafts
  FOR INSERT TO authenticated
  WITH CHECK (user_id = (SELECT auth.uid()) AND public.is_chat_member(chat_id));
DROP POLICY IF EXISTS chat_drafts_update_own ON public.chat_drafts;
CREATE POLICY chat_drafts_update_own ON public.chat_drafts
  FOR UPDATE TO authenticated
  USING (user_id = (SELECT auth.uid()) AND public.is_chat_member(chat_id))
  WITH CHECK (user_id = (SELECT auth.uid()) AND public.is_chat_member(chat_id));
DROP POLICY IF EXISTS chat_drafts_delete_own ON public.chat_drafts;
CREATE POLICY chat_drafts_delete_own ON public.chat_drafts
  FOR DELETE TO authenticated
  USING (user_id = (SELECT auth.uid()));
GRANT SELECT, INSERT, UPDATE (body, updated_at), DELETE ON public.chat_drafts TO authenticated;

REVOKE ALL ON FUNCTION public.set_message_edited_at() FROM PUBLIC, anon, authenticated;

-- Prevent replies from referencing a message in another chat and prevent
-- forwarding a source message the caller cannot access.
CREATE OR REPLACE FUNCTION public.validate_message_action_references()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = ''
AS $$
DECLARE
  referenced_chat uuid;
BEGIN
  IF NEW.reply_to_message_id IS NOT NULL THEN
    SELECT m.chat_id INTO referenced_chat
    FROM public.messages AS m
    WHERE m.id = NEW.reply_to_message_id;
    IF referenced_chat IS NULL OR referenced_chat <> NEW.chat_id THEN
      RAISE EXCEPTION 'Reply target must belong to the same chat';
    END IF;
  END IF;

  IF NEW.forwarded_from_message_id IS NOT NULL THEN
    SELECT m.chat_id INTO referenced_chat
    FROM public.messages AS m
    WHERE m.id = NEW.forwarded_from_message_id;
    IF referenced_chat IS NULL OR NOT public.is_chat_member(referenced_chat) THEN
      RAISE EXCEPTION 'Forward source is unavailable';
    END IF;
  END IF;

  RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS messages_validate_action_references ON public.messages;
CREATE TRIGGER messages_validate_action_references
BEFORE INSERT OR UPDATE OF reply_to_message_id, forwarded_from_message_id, chat_id
ON public.messages
FOR EACH ROW EXECUTE FUNCTION public.validate_message_action_references();

REVOKE ALL ON FUNCTION public.validate_message_action_references() FROM PUBLIC, anon, authenticated;
