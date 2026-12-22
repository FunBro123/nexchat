-- Prevent direct story inserts from bypassing the atomic contacts-except audience write.
-- Keep ordinary audience modes compatible with older clients; contacts_except must use the RPC.
CREATE OR REPLACE FUNCTION public.create_story_with_audience(
  p_story_id uuid,
  p_media_path text,
  p_media_mime text,
  p_caption text,
  p_audience text,
  p_selected_user_ids uuid[] DEFAULT '{}'::uuid[],
  p_expires_at timestamptz DEFAULT (pg_catalog.now() + interval '24 hours')
)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
  v_owner_id uuid := auth.uid();
  v_selected_ids uuid[] := COALESCE(p_selected_user_ids, '{}'::uuid[]);
BEGIN
  IF v_owner_id IS NULL THEN
    RAISE EXCEPTION 'Authentication required' USING ERRCODE = '28000';
  END IF;

  IF p_audience IS NULL OR p_audience NOT IN (
    'everyone', 'contacts', 'close_friends', 'selected', 'contacts_except'
  ) THEN
    RAISE EXCEPTION 'Invalid story audience' USING ERRCODE = '22023';
  END IF;

  IF p_audience IN ('selected', 'contacts_except')
     AND COALESCE(cardinality(v_selected_ids), 0) = 0 THEN
    RAISE EXCEPTION 'Select at least one user for this audience' USING ERRCODE = '22023';
  END IF;

  IF p_audience NOT IN ('selected', 'contacts_except')
     AND COALESCE(cardinality(v_selected_ids), 0) > 0 THEN
    RAISE EXCEPTION 'Selected users are not valid for this audience' USING ERRCODE = '22023';
  END IF;

  INSERT INTO public.stories (
    id, owner_id, media_path, media_mime, caption, audience, expires_at
  ) VALUES (
    p_story_id, v_owner_id, p_media_path, p_media_mime,
    COALESCE(p_caption, ''), p_audience, p_expires_at
  );

  IF p_audience IN ('selected', 'contacts_except') THEN
    INSERT INTO public.story_audience_users (
      story_id, owner_id, user_id, included
    )
    SELECT p_story_id, v_owner_id, selected.user_id, p_audience = 'selected'
    FROM (SELECT DISTINCT unnest(v_selected_ids) AS user_id) AS selected;
  END IF;

  RETURN p_story_id;
END;
$function$;

REVOKE ALL ON FUNCTION public.create_story_with_audience(
  uuid, text, text, text, text, uuid[], timestamptz
) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.create_story_with_audience(
  uuid, text, text, text, text, uuid[], timestamptz
) TO authenticated;

DROP POLICY IF EXISTS stories_insert_own ON public.stories;
CREATE POLICY stories_insert_own
ON public.stories
FOR INSERT
TO authenticated
WITH CHECK (
  owner_id = (SELECT auth.uid())
  AND audience <> 'contacts_except'
);
