-- Trigger-only helper: prevent direct RPC invocation by every API role.
-- Trigger execution continues to work; PostgreSQL does not re-check EXECUTE
-- privileges when a trigger invokes its already-bound trigger function.
revoke execute on function public.handle_new_user_profile() from public, anon, authenticated;