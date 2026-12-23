-- Scheduled messages shared by Android and Web.
-- Users can manage only their own queue; only the service role can dispatch due rows.
CREATE TABLE IF NOT EXISTS public.scheduled_messages (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  chat_id uuid NOT NULL REFERENCES public.chats(id) ON DELETE CASCADE,
  sender_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  body text NOT NULL CHECK (length(btrim(body)) BETWEEN 1 AND 10000),
  reply_to_message_id uuid REFERENCES public.messages(id) ON DELETE SET NULL,
  scheduled_for timestamptz NOT NULL,
  status text NOT NULL DEFAULT 'pending'
    CHECK (status IN ('pending', 'sent', 'cancelled', 'failed')),
  message_id uuid REFERENCES public.messages(id) ON DELETE SET NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  sent_at timestamptz,
  CHECK (scheduled_for > created_at AND scheduled_for <= created_at + interval '365 days')
);

CREATE INDEX IF NOT EXISTS scheduled_messages_due_idx
  ON public.scheduled_messages (scheduled_for, id)
  WHERE status = 'pending';
CREATE INDEX IF NOT EXISTS scheduled_messages_owner_idx
  ON public.scheduled_messages (sender_id, scheduled_for DESC);

ALTER TABLE public.scheduled_messages ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS scheduled_messages_select_own ON public.scheduled_messages;
CREATE POLICY scheduled_messages_select_own ON public.scheduled_messages
  FOR SELECT TO authenticated
  USING (sender_id = (SELECT auth.uid()) AND public.is_chat_member(chat_id));

DROP POLICY IF EXISTS scheduled_messages_insert_own ON public.scheduled_messages;
CREATE POLICY scheduled_messages_insert_own ON public.scheduled_messages
  FOR INSERT TO authenticated
  WITH CHECK (
    sender_id = (SELECT auth.uid())
    AND public.is_chat_member(chat_id)
    AND scheduled_for > now()
    AND scheduled_for <= now() + interval '365 days'
    AND status = 'pending'
    AND message_id IS NULL
  );

DROP POLICY IF EXISTS scheduled_messages_update_own ON public.scheduled_messages;
CREATE POLICY scheduled_messages_update_own ON public.scheduled_messages
  FOR UPDATE TO authenticated
  USING (sender_id = (SELECT auth.uid()) AND status = 'pending' AND public.is_chat_member(chat_id))
  WITH CHECK (
    sender_id = (SELECT auth.uid())
    AND status IN ('pending', 'cancelled')
    AND message_id IS NULL
    AND public.is_chat_member(chat_id)
  );

DROP POLICY IF EXISTS scheduled_messages_delete_own ON public.scheduled_messages;
CREATE POLICY scheduled_messages_delete_own ON public.scheduled_messages
  FOR DELETE TO authenticated
  USING (sender_id = (SELECT auth.uid()) AND status IN ('pending', 'cancelled'));

GRANT SELECT, INSERT, UPDATE (body, scheduled_for, status), DELETE
  ON public.scheduled_messages TO authenticated;
REVOKE ALL ON public.scheduled_messages FROM anon;

-- Atomic dispatch: SKIP LOCKED prevents concurrent cron runs from duplicating messages.
CREATE OR REPLACE FUNCTION public.dispatch_due_scheduled_messages(p_limit integer DEFAULT 50)
RETURNS TABLE (scheduled_id uuid, message_id uuid, sender_id uuid, chat_id uuid)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  item public.scheduled_messages%ROWTYPE;
  created_message_id uuid;
BEGIN
  IF auth.role() <> 'service_role' THEN
    RAISE EXCEPTION 'service role required' USING ERRCODE = '42501';
  END IF;

  FOR item IN
    SELECT sm.*
    FROM public.scheduled_messages AS sm
    WHERE sm.status = 'pending'
      AND sm.scheduled_for <= now()
    ORDER BY sm.scheduled_for, sm.id
    FOR UPDATE SKIP LOCKED
    LIMIT LEAST(GREATEST(COALESCE(p_limit, 50), 1), 100)
  LOOP
    IF NOT EXISTS (
      SELECT 1 FROM public.chat_members AS cm
      WHERE cm.chat_id = item.chat_id AND cm.user_id = item.sender_id
    ) THEN
      UPDATE public.scheduled_messages SET status = 'failed' WHERE id = item.id;
      CONTINUE;
    END IF;

    IF item.reply_to_message_id IS NOT NULL AND NOT EXISTS (
      SELECT 1 FROM public.messages AS reply
      WHERE reply.id = item.reply_to_message_id AND reply.chat_id = item.chat_id
    ) THEN
      UPDATE public.scheduled_messages SET status = 'failed' WHERE id = item.id;
      CONTINUE;
    END IF;

    INSERT INTO public.messages (chat_id, sender_id, body, message_type, reply_to_message_id, silent)
    VALUES (item.chat_id, item.sender_id, item.body, 'text', item.reply_to_message_id, false)
    RETURNING id INTO created_message_id;

    UPDATE public.scheduled_messages
      SET status = 'sent', message_id = created_message_id, sent_at = now()
      WHERE id = item.id;

    scheduled_id := item.id;
    message_id := created_message_id;
    sender_id := item.sender_id;
    chat_id := item.chat_id;
    RETURN NEXT;
  END LOOP;
END;
$$;

REVOKE ALL ON FUNCTION public.dispatch_due_scheduled_messages(integer) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.dispatch_due_scheduled_messages(integer) TO service_role;

COMMENT ON TABLE public.scheduled_messages IS
  'Cross-platform scheduled message queue. Dispatch is atomic and service-role only.';
