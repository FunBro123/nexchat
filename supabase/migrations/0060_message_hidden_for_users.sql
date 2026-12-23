-- Per-user message hiding. This never deletes or changes the shared message row.
CREATE TABLE IF NOT EXISTS public.message_hidden_for_users (
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  message_id uuid NOT NULL REFERENCES public.messages(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, message_id)
);

CREATE INDEX IF NOT EXISTS message_hidden_for_users_message_idx
  ON public.message_hidden_for_users (message_id);

ALTER TABLE public.message_hidden_for_users ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS message_hidden_select_own ON public.message_hidden_for_users;
CREATE POLICY message_hidden_select_own
  ON public.message_hidden_for_users
  FOR SELECT TO authenticated
  USING (user_id = (SELECT auth.uid()));

DROP POLICY IF EXISTS message_hidden_insert_own_member ON public.message_hidden_for_users;
CREATE POLICY message_hidden_insert_own_member
  ON public.message_hidden_for_users
  FOR INSERT TO authenticated
  WITH CHECK (
    user_id = (SELECT auth.uid())
    AND EXISTS (
      SELECT 1
      FROM public.messages AS m
      WHERE m.id = message_id
        AND public.is_chat_member(m.chat_id)
    )
  );

DROP POLICY IF EXISTS message_hidden_delete_own ON public.message_hidden_for_users;
CREATE POLICY message_hidden_delete_own
  ON public.message_hidden_for_users
  FOR DELETE TO authenticated
  USING (user_id = (SELECT auth.uid()));

REVOKE ALL ON public.message_hidden_for_users FROM PUBLIC, anon;
GRANT SELECT, INSERT, DELETE ON public.message_hidden_for_users TO authenticated;

COMMENT ON TABLE public.message_hidden_for_users IS
  'Per-user message visibility. Hiding a message never deletes it for other chat participants.';
