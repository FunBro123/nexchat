-- Persistent admin-password throttling.
-- Failed attempts return false (rather than raising) so PostgreSQL commits the
-- lockout counter instead of rolling it back with the failed RPC transaction.

CREATE TABLE IF NOT EXISTS private.admin_auth_attempts (
  user_id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
  failed_attempts integer NOT NULL DEFAULT 0
    CHECK (failed_attempts >= 0 AND failed_attempts <= 5),
  window_started_at timestamptz NOT NULL DEFAULT now(),
  locked_until timestamptz,
  updated_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE private.admin_auth_attempts ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON TABLE private.admin_auth_attempts FROM PUBLIC, anon, authenticated;

CREATE OR REPLACE FUNCTION private.verify_admin_password_throttled(p_password text)
RETURNS boolean
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
  v_user_id uuid := (SELECT auth.uid());
  v_hash text;
  v_failed integer;
  v_window timestamptz;
  v_locked_until timestamptz;
  v_now timestamptz := pg_catalog.now();
  v_next_failed integer;
  v_next_window timestamptz;
BEGIN
  IF v_user_id IS NULL OR NOT private.is_admin_user(v_user_id) THEN
    RETURN false;
  END IF;

  INSERT INTO private.admin_auth_attempts(user_id)
  VALUES (v_user_id)
  ON CONFLICT (user_id) DO NOTHING;

  SELECT failed_attempts, window_started_at, locked_until
    INTO v_failed, v_window, v_locked_until
  FROM private.admin_auth_attempts
  WHERE user_id = v_user_id
  FOR UPDATE;

  IF v_locked_until IS NOT NULL AND v_locked_until > v_now THEN
    RETURN false;
  END IF;

  IF v_window <= v_now - interval '15 minutes' THEN
    v_failed := 0;
    v_window := v_now;
    UPDATE private.admin_auth_attempts
    SET failed_attempts = 0, window_started_at = v_now,
        locked_until = NULL, updated_at = v_now
    WHERE user_id = v_user_id;
  END IF;

  SELECT password_hash INTO v_hash
  FROM private.admin_settings
  WHERE id = 1;

  IF v_hash IS NOT NULL
     AND p_password IS NOT NULL
     AND extensions.crypt(p_password, v_hash) = v_hash THEN
    DELETE FROM private.admin_auth_attempts WHERE user_id = v_user_id;
    RETURN true;
  END IF;

  v_next_failed := LEAST(v_failed + 1, 5);
  v_next_window := v_window;

  UPDATE private.admin_auth_attempts
  SET failed_attempts = v_next_failed,
      window_started_at = v_next_window,
      locked_until = CASE
        WHEN v_next_failed >= 5 THEN v_now + interval '15 minutes'
        ELSE NULL
      END,
      updated_at = v_now
  WHERE user_id = v_user_id;

  RETURN false;
END;
$function$;

-- Every admin operation must enforce the same persistent throttle.
CREATE OR REPLACE FUNCTION private.admin_set_password_impl(
  p_new_password text,
  p_current_password text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE stored_hash text;
DECLARE actor_role text;
BEGIN
  SELECT role INTO actor_role FROM private.admin_accounts
  WHERE user_id = (SELECT auth.uid());

  IF actor_role IS NULL THEN
    RAISE EXCEPTION 'Administrator access required' USING ERRCODE = '42501';
  END IF;
  IF p_new_password IS NULL OR char_length(p_new_password) < 12 OR char_length(p_new_password) > 256 THEN
    RAISE EXCEPTION 'Administrator password must contain 12 to 256 characters';
  END IF;

  SELECT password_hash INTO stored_hash FROM private.admin_settings WHERE id = 1;
  IF stored_hash IS NULL THEN
    IF actor_role <> 'owner' THEN
      RAISE EXCEPTION 'Only the owner can initialize the administrator password' USING ERRCODE = '42501';
    END IF;
  ELSE
    IF NOT private.verify_admin_password_throttled(p_current_password) THEN
      RETURN;
    END IF;
  END IF;

  UPDATE private.admin_settings
  SET password_hash = extensions.crypt(p_new_password, extensions.gen_salt('bf', 12)),
      password_updated_at = now(),
      updated_by = (SELECT auth.uid())
  WHERE id = 1;

  INSERT INTO private.admin_audit_logs(actor_id, action, details)
  VALUES ((SELECT auth.uid()), 'admin_password_updated', '{}'::jsonb);
END;
$function$;

CREATE OR REPLACE FUNCTION private.admin_list_profiles_impl(
  p_password text,
  p_search text DEFAULT '',
  p_limit integer DEFAULT 50
)
RETURNS TABLE (
  id uuid,
  username text,
  display_name text,
  badge_type text,
  badge_label text,
  badge_platform text,
  badge_verified_at timestamptz,
  created_at timestamptz
)
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
  IF NOT private.verify_admin_password_throttled(p_password) THEN
    RETURN;
  END IF;

  RETURN QUERY
  SELECT p.id, p.username, p.display_name, p.badge_type, p.badge_label,
         p.badge_platform, p.badge_verified_at, p.created_at
  FROM public.profiles p
  WHERE coalesce(p_search, '') = ''
     OR p.username ILIKE '%' || p_search || '%'
     OR p.display_name ILIKE '%' || p_search || '%'
  ORDER BY p.created_at DESC
  LIMIT LEAST(GREATEST(coalesce(p_limit, 50), 1), 100);
END;
$function$;

CREATE OR REPLACE FUNCTION private.admin_set_profile_badge_impl(
  p_password text,
  p_user_id uuid,
  p_badge_type text,
  p_badge_label text DEFAULT NULL,
  p_badge_platform text DEFAULT NULL
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
  IF NOT private.verify_admin_password_throttled(p_password) THEN
    RETURN;
  END IF;

  IF p_badge_type IS NULL THEN
    UPDATE public.profiles
    SET badge_type = NULL, badge_label = NULL, badge_platform = NULL,
        badge_verified_at = NULL, badge_verified_by = NULL
    WHERE id = p_user_id;
    IF NOT FOUND THEN RAISE EXCEPTION 'Profile not found'; END IF;
    INSERT INTO private.admin_audit_logs(actor_id, target_user_id, action)
    VALUES ((SELECT auth.uid()), p_user_id, 'profile_badge_removed');
    RETURN;
  END IF;

  IF p_badge_type NOT IN ('developer', 'blogger', 'verified', 'other') THEN
    RAISE EXCEPTION 'Unsupported badge type';
  END IF;
  IF p_badge_label IS NULL OR char_length(btrim(p_badge_label)) < 3
     OR char_length(p_badge_label) > 120 THEN
    RAISE EXCEPTION 'Badge label must contain 3 to 120 characters';
  END IF;
  IF p_badge_platform IS NOT NULL AND char_length(p_badge_platform) > 40 THEN
    RAISE EXCEPTION 'Badge platform is too long';
  END IF;

  UPDATE public.profiles
  SET badge_type = p_badge_type,
      badge_label = btrim(p_badge_label),
      badge_platform = nullif(btrim(coalesce(p_badge_platform, '')), ''),
      badge_verified_at = now(),
      badge_verified_by = (SELECT auth.uid())
  WHERE id = p_user_id;
  IF NOT FOUND THEN RAISE EXCEPTION 'Profile not found'; END IF;

  INSERT INTO private.admin_audit_logs(actor_id, target_user_id, action, details)
  VALUES (
    (SELECT auth.uid()), p_user_id, 'profile_badge_set',
    jsonb_build_object('badge_type', p_badge_type, 'badge_label', btrim(p_badge_label),
                       'badge_platform', nullif(btrim(coalesce(p_badge_platform, '')), ''))
  );
END;
$function$;

CREATE OR REPLACE FUNCTION private.admin_list_audit_impl(p_password text, p_limit integer DEFAULT 50)
RETURNS TABLE (
  id bigint, actor_id uuid, target_user_id uuid, action text, details jsonb, created_at timestamptz
)
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
  IF NOT private.verify_admin_password_throttled(p_password) THEN
    RETURN;
  END IF;

  RETURN QUERY
  SELECT l.id, l.actor_id, l.target_user_id, l.action, l.details, l.created_at
  FROM private.admin_audit_logs l
  ORDER BY l.created_at DESC
  LIMIT LEAST(GREATEST(coalesce(p_limit, 50), 1), 100);
END;
$function$;

-- A dedicated login check gives the UI an unambiguous boolean result.
CREATE OR REPLACE FUNCTION public.admin_authenticate(p_password text)
RETURNS boolean
LANGUAGE sql
VOLATILE
SECURITY DEFINER
SET search_path = ''
AS $function$
  SELECT private.verify_admin_password_throttled(p_password);
$function$;

REVOKE ALL ON FUNCTION private.verify_admin_password_throttled(text) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION private.require_admin_password(text) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.admin_authenticate(text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.admin_authenticate(text) TO authenticated;

-- Public wrappers that call stateful authentication must not claim STABLE.
ALTER FUNCTION public.admin_list_profiles(text, text, integer) VOLATILE;
ALTER FUNCTION public.admin_list_audit(text, integer) VOLATILE;
