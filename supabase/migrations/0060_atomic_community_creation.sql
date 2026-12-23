-- Create a community, its owner membership and the default channel atomically.
-- SECURITY INVOKER is intentional: authenticated RLS policies remain in force.
CREATE OR REPLACE FUNCTION public.create_community(
  p_name text,
  p_description text DEFAULT '',
  p_visibility text DEFAULT 'public'
)
RETURNS uuid
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path = ''
AS $function$
DECLARE
  v_user_id uuid := (SELECT auth.uid());
  v_community_id uuid;
  v_name text := btrim(coalesce(p_name, ''));
  v_description text := coalesce(p_description, '');
  v_visibility text := coalesce(p_visibility, 'public');
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Authentication required' USING ERRCODE = '28000';
  END IF;

  IF char_length(v_name) < 2 OR char_length(v_name) > 60 THEN
    RAISE EXCEPTION 'Community name must contain 2 to 60 characters' USING ERRCODE = '22023';
  END IF;

  IF char_length(v_description) > 500 THEN
    RAISE EXCEPTION 'Community description must not exceed 500 characters' USING ERRCODE = '22023';
  END IF;

  IF v_visibility NOT IN ('public', 'private') THEN
    RAISE EXCEPTION 'Invalid community visibility' USING ERRCODE = '22023';
  END IF;

  INSERT INTO public.communities (owner_id, name, description, visibility)
  VALUES (v_user_id, v_name, v_description, v_visibility)
  RETURNING id INTO v_community_id;

  INSERT INTO public.community_members (community_id, user_id, role)
  VALUES (v_community_id, v_user_id, 'owner');

  INSERT INTO public.community_channels (community_id, name, description, created_by)
  VALUES (v_community_id, 'общий', 'Главный канал сообщества', v_user_id);

  RETURN v_community_id;
END;
$function$;

REVOKE ALL ON FUNCTION public.create_community(text, text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.create_community(text, text, text) TO authenticated;
