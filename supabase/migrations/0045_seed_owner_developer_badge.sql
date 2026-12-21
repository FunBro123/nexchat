-- Give the pre-provisioned NEXCHAT owner the official developer badge.
-- This one-time seed runs in the migration transaction; the protection trigger
-- is re-enabled before the migration completes.
ALTER TABLE public.profiles DISABLE TRIGGER protect_profile_badge_fields;

DO $seed$
DECLARE
  owner_id uuid;
  owner_count integer;
BEGIN
  SELECT count(*), min(user_id::text)::uuid
    INTO owner_count, owner_id
  FROM private.admin_accounts
  WHERE role = 'owner';

  IF owner_count <> 1 OR owner_id IS NULL THEN
    RAISE EXCEPTION 'Expected exactly one NEXCHAT owner; found %', owner_count;
  END IF;

  UPDATE public.profiles
  SET badge_type = 'developer',
      badge_label = 'Официальный разработчик приложения',
      badge_platform = NULL,
      badge_verified_at = now(),
      badge_verified_by = owner_id
  WHERE id = owner_id
    AND lower(username) = 'mapakhin';

  IF NOT FOUND THEN
    RAISE EXCEPTION 'The provisioned @mapakhin owner profile was not found';
  END IF;
END
$seed$;

ALTER TABLE public.profiles ENABLE TRIGGER protect_profile_badge_fields;
