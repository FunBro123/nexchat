-- Per-user notification preference for each chat.
-- Existing chat membership and RLS policies remain the authority for access.
ALTER TABLE public.chat_preferences
  ADD COLUMN IF NOT EXISTS notifications_enabled boolean NOT NULL DEFAULT true;

COMMENT ON COLUMN public.chat_preferences.notifications_enabled IS
  'Whether this user receives local message notifications for this chat. Does not affect other members.';

REVOKE UPDATE ON public.chat_preferences FROM authenticated;
GRANT UPDATE (is_archived, folder_name, notifications_enabled)
  ON public.chat_preferences TO authenticated;
