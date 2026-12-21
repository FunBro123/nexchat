-- NEXCHAT official profile badges and protected administration foundation.
-- The owner is provisioned from the explicitly identified @mapakhin account.
-- No public "claim admin" flow exists.

CREATE SCHEMA IF NOT EXISTS private;
REVOKE ALL ON SCHEMA private FROM PUBLIC, anon;
GRANT USAGE ON SCHEMA private TO authenticated;

CREATE TABLE IF NOT EXISTS private.admin_accounts (
  user_id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
  role text NOT NULL CHECK (role IN ('owner', 'admin')),
  created_at timestamptz NOT NULL DEFAULT now(),
  created_by uuid NULL REFERENCES auth.users(id) ON DELETE SET NULL
);
ALTER TABLE private.admin_accounts ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON private.admin_accounts FROM PUBLIC, anon, authenticated;

CREATE TABLE IF NOT EXISTS private.admin_settings (
  id smallint PRIMARY KEY DEFAULT 1 CHECK (id = 1),
  password_hash text,
  password_updated_at timestamptz,
  updated_by uuid REFERENCES auth.users(id) ON DELETE SET NULL
);
ALTER TABLE private.admin_settings ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON private.admin_settings FROM PUBLIC, anon, authenticated;
INSERT INTO private.admin_settings(id) VALUES (1) ON CONFLICT (id) DO NOTHING;

CREATE TABLE IF NOT EXISTS private.admin_audit_logs (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  actor_id uuid REFERENCES auth.users(id) ON DELETE SET NULL,
  target_user_id uuid REFERENCES auth.users(id) ON DELETE SET NULL,
  action text NOT NULL,
  details jsonb NOT NULL DEFAULT '{}'::jsonb,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS admin_audit_logs_created_idx
  ON private.admin_audit_logs(created_at DESC);
ALTER TABLE private.admin_audit_logs ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON private.admin_audit_logs FROM PUBLIC, anon, authenticated;

DO $owner_seed$
DECLARE owner_count integer;
BEGIN
  SELECT count(*) INTO owner_count
  FROM public.profiles
  WHERE lower(username) = 'mapakhin';

  IF owner_count <> 1 THEN
    RAISE EXCEPTION 'Expected exactly one @mapakhin profile to provision NEXCHAT owner; found %', owner_count;
  END IF;

  INSERT INTO private.admin_accounts(user_id, role)
  SELECT id, 'owner'
  FROM public.profiles
  WHERE lower(username) = 'mapakhin'
  ON CONFLICT (user_id) DO UPDATE SET role = 'owner';
END
$owner_seed$;

ALTER TABLE public.profiles
  ADD COLUMN IF NOT EXISTS badge_type text,
  ADD COLUMN IF NOT EXISTS badge_label text,
  ADD COLUMN IF NOT EXISTS badge_platform text,
  ADD COLUMN IF NOT EXISTS badge_verified_at timestamptz,
  ADD COLUMN IF NOT EXISTS badge_verified_by uuid REFERENCES auth.users(id) ON DELETE SET NULL;

DO $badge_constraints$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'profiles_badge_type_check') THEN
    ALTER TABLE public.profiles ADD CONSTRAINT profiles_badge_type_check
      CHECK (badge_type IS NULL OR badge_type IN ('developer', 'blogger', 'verified', 'other'));
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'profiles_badge_label_check') THEN
    ALTER TABLE public.profiles ADD CONSTRAINT profiles_badge_label_check
      CHECK (badge_label IS NULL OR char_length(badge_label) BETWEEN 3 AND 120);
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'profiles_badge_platform_check') THEN
    ALTER TABLE public.profiles ADD CONSTRAINT profiles_badge_platform_check
      CHECK (badge_platform IS NULL OR char_length(badge_platform) <= 40);
  END IF;
END
$badge_constraints$;

CREATE OR REPLACE FUNCTION private.is_admin_user(p_user_id uuid)
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $function$
  SELECT EXISTS (
    SELECT 1 FROM private.admin_accounts a
    WHERE a.user_id = p_user_id
  );
$function$;

CREATE OR REPLACE FUNCTION private.guard_profile_badge_fields()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
  IF ROW(NEW.badge_type, NEW.badge_label, NEW.badge_platform,
         NEW.badge_verified_at, NEW.badge_verified_by)
     IS DISTINCT FROM
     ROW(OLD.badge_type, OLD.badge_label, OLD.badge_platform,
         OLD.badge_verified_at, OLD.badge_verified_by)
     AND NOT private.is_admin_user((SELECT auth.uid())) THEN
    RAISE EXCEPTION 'Only NEXCHAT administrators can change official profile badges'
      USING ERRCODE = '42501';
  END IF;
  RETURN NEW;
END;
$function$;

DROP TRIGGER IF EXISTS protect_profile_badge_fields ON public.profiles;
CREATE TRIGGER protect_profile_badge_fields
BEFORE UPDATE ON public.profiles
FOR EACH ROW EXECUTE FUNCTION private.guard_profile_badge_fields();

CREATE OR REPLACE FUNCTION private.require_admin_password(p_password text)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE stored_hash text;
BEGIN
  IF NOT private.is_admin_user((SELECT auth.uid())) THEN
    RAISE EXCEPTION 'Administrator access required' USING ERRCODE = '42501';
  END IF;

  SELECT password_hash INTO stored_hash
  FROM private.admin_settings WHERE id = 1;

  IF stored_hash IS NULL OR p_password IS NULL
     OR extensions.crypt(p_password, stored_hash) <> stored_hash THEN
    RAISE EXCEPTION 'Invalid administrator password' USING ERRCODE = '42501';
  END IF;
END;
$function$;

CREATE OR REPLACE FUNCTION private.admin_password_is_set_impl()
RETURNS boolean
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
  IF NOT private.is_admin_user((SELECT auth.uid())) THEN
    RETURN false;
  END IF;
  RETURN EXISTS (
    SELECT 1 FROM private.admin_settings
    WHERE id = 1 AND password_hash IS NOT NULL
  );
END;
$function$;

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
    PERFORM private.require_admin_password(p_current_password);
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
STABLE
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
  PERFORM private.require_admin_password(p_password);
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
  PERFORM private.require_admin_password(p_password);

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
STABLE
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
  PERFORM private.require_admin_password(p_password);
  RETURN QUERY
  SELECT l.id, l.actor_id, l.target_user_id, l.action, l.details, l.created_at
  FROM private.admin_audit_logs l
  ORDER BY l.created_at DESC
  LIMIT LEAST(GREATEST(coalesce(p_limit, 50), 1), 100);
END;
$function$;

REVOKE ALL ON FUNCTION private.is_admin_user(uuid) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION private.guard_profile_badge_fields() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION private.require_admin_password(text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION private.admin_password_is_set_impl() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION private.admin_set_password_impl(text, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION private.admin_list_profiles_impl(text, text, integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION private.admin_set_profile_badge_impl(text, uuid, text, text, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION private.admin_list_audit_impl(text, integer) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION private.is_admin_user(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION private.require_admin_password(text) TO authenticated;
GRANT EXECUTE ON FUNCTION private.admin_password_is_set_impl() TO authenticated;
GRANT EXECUTE ON FUNCTION private.admin_set_password_impl(text, text) TO authenticated;
GRANT EXECUTE ON FUNCTION private.admin_list_profiles_impl(text, text, integer) TO authenticated;
GRANT EXECUTE ON FUNCTION private.admin_set_profile_badge_impl(text, uuid, text, text, text) TO authenticated;
GRANT EXECUTE ON FUNCTION private.admin_list_audit_impl(text, integer) TO authenticated;

CREATE OR REPLACE FUNCTION public.admin_is_current_user()
RETURNS boolean
LANGUAGE sql STABLE SECURITY INVOKER SET search_path = ''
AS $function$ SELECT private.is_admin_user((SELECT auth.uid())); $function$;

CREATE OR REPLACE FUNCTION public.admin_password_is_set()
RETURNS boolean
LANGUAGE sql STABLE SECURITY INVOKER SET search_path = ''
AS $function$ SELECT private.admin_password_is_set_impl(); $function$;

CREATE OR REPLACE FUNCTION public.admin_set_password(
  p_new_password text,
  p_current_password text DEFAULT NULL
)
RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = ''
AS $function$
  SELECT private.admin_set_password_impl(p_new_password, p_current_password);
$function$;

CREATE OR REPLACE FUNCTION public.admin_list_profiles(
  p_password text,
  p_search text DEFAULT '',
  p_limit integer DEFAULT 50
)
RETURNS TABLE (
  id uuid, username text, display_name text, badge_type text, badge_label text,
  badge_platform text, badge_verified_at timestamptz, created_at timestamptz
)
LANGUAGE sql STABLE SECURITY INVOKER SET search_path = ''
AS $function$
  SELECT * FROM private.admin_list_profiles_impl(p_password, p_search, p_limit);
$function$;

CREATE OR REPLACE FUNCTION public.admin_set_profile_badge(
  p_password text,
  p_user_id uuid,
  p_badge_type text,
  p_badge_label text DEFAULT NULL,
  p_badge_platform text DEFAULT NULL
)
RETURNS void
LANGUAGE sql SECURITY INVOKER SET search_path = ''
AS $function$
  SELECT private.admin_set_profile_badge_impl(
    p_password, p_user_id, p_badge_type, p_badge_label, p_badge_platform
  );
$function$;

CREATE OR REPLACE FUNCTION public.admin_list_audit(p_password text, p_limit integer DEFAULT 50)
RETURNS TABLE (
  id bigint, actor_id uuid, target_user_id uuid, action text, details jsonb, created_at timestamptz
)
LANGUAGE sql STABLE SECURITY INVOKER SET search_path = ''
AS $function$
  SELECT * FROM private.admin_list_audit_impl(p_password, p_limit);
$function$;

REVOKE ALL ON FUNCTION public.admin_is_current_user() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.admin_password_is_set() FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.admin_set_password(text, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.admin_list_profiles(text, text, integer) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.admin_set_profile_badge(text, uuid, text, text, text) FROM PUBLIC, anon;
REVOKE ALL ON FUNCTION public.admin_list_audit(text, integer) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.admin_is_current_user() TO authenticated;
GRANT EXECUTE ON FUNCTION public.admin_password_is_set() TO authenticated;
GRANT EXECUTE ON FUNCTION public.admin_set_password(text, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.admin_list_profiles(text, text, integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.admin_set_profile_badge(text, uuid, text, text, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.admin_list_audit(text, integer) TO authenticated;
