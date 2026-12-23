-- Optional quiet delivery flag. Silent messages remain visible in chat history;
-- only push/local notification delivery is suppressed.
ALTER TABLE public.messages
  ADD COLUMN IF NOT EXISTS silent boolean NOT NULL DEFAULT false;

COMMENT ON COLUMN public.messages.silent IS
  'When true, suppress push and local notifications for this message; does not hide the message.';
