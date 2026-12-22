-- Fix the contacts_except audience: selected users are exclusions,
-- while every other direct contact is allowed to view the story.
-- Also bind the helper to the authenticated viewer and pin search_path.

CREATE OR REPLACE FUNCTION private.can_view_story(
  p_story_id uuid,
  p_viewer_id uuid
)
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $function$
  SELECT
    p_viewer_id = (SELECT auth.uid())
    AND EXISTS (
      SELECT 1
      FROM public.stories AS s
      WHERE s.id = p_story_id
        AND s.expires_at > pg_catalog.now()
        AND (
          s.owner_id = p_viewer_id
          OR s.audience = 'everyone'
          OR (
            s.audience = 'contacts'
            AND EXISTS (
              SELECT 1
              FROM public.chat_members AS mine
              JOIN public.chat_members AS theirs
                ON theirs.chat_id = mine.chat_id
              JOIN public.chats AS c
                ON c.id = mine.chat_id
              WHERE mine.user_id = p_viewer_id
                AND theirs.user_id = s.owner_id
                AND c.is_group = false
            )
          )
          OR (
            s.audience = 'close_friends'
            AND EXISTS (
              SELECT 1
              FROM public.story_close_friends AS cf
              WHERE cf.owner_id = s.owner_id
                AND cf.friend_id = p_viewer_id
            )
          )
          OR (
            s.audience = 'selected'
            AND EXISTS (
              SELECT 1
              FROM public.story_audience_users AS au
              WHERE au.story_id = s.id
                AND au.owner_id = s.owner_id
                AND au.user_id = p_viewer_id
                AND au.included = true
            )
          )
          OR (
            s.audience = 'contacts_except'
            AND EXISTS (
              SELECT 1
              FROM public.chat_members AS mine
              JOIN public.chat_members AS theirs
                ON theirs.chat_id = mine.chat_id
              JOIN public.chats AS c
                ON c.id = mine.chat_id
              WHERE mine.user_id = p_viewer_id
                AND theirs.user_id = s.owner_id
                AND c.is_group = false
            )
            AND EXISTS (
              SELECT 1
              FROM public.story_audience_users AS au
              WHERE au.story_id = s.id
                AND au.owner_id = s.owner_id
                AND au.included = false
            )
            AND NOT EXISTS (
              SELECT 1
              FROM public.story_audience_users AS au
              WHERE au.story_id = s.id
                AND au.owner_id = s.owner_id
                AND au.user_id = p_viewer_id
                AND au.included = false
            )
          )
        )
    );
$function$;

ALTER FUNCTION private.can_view_story_media(uuid, uuid, uuid)
  SET search_path = '';
