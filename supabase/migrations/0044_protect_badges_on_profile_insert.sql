CREATE OR REPLACE FUNCTION private.guard_profile_badge_fields()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF ROW(NEW.badge_type, NEW.badge_label, NEW.badge_platform,
           NEW.badge_verified_at, NEW.badge_verified_by)
       IS DISTINCT FROM ROW(NULL::text, NULL::text, NULL::text,
                             NULL::timestamptz, NULL::uuid)
       AND NOT private.is_admin_user((SELECT auth.uid())) THEN
      RAISE EXCEPTION 'Only NEXCHAT administrators can assign official profile badges'
        USING ERRCODE = '42501';
    END IF;
  ELSIF ROW(NEW.badge_type, NEW.badge_label, NEW.badge_platform,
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
BEFORE INSERT OR UPDATE ON public.profiles
FOR EACH ROW EXECUTE FUNCTION private.guard_profile_badge_fields();