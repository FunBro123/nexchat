-- Tighten storage object ownership and participant/view update permissions.
-- These rules match the existing Android and web client request shapes.

DROP POLICY IF EXISTS "Chat members upload media" ON storage.objects;
CREATE POLICY "Chat members upload own media"
ON storage.objects
FOR INSERT
TO authenticated
WITH CHECK (
  bucket_id = 'chat-media'
  AND (storage.foldername(objects.name))[2] = (SELECT auth.uid())::text
  AND EXISTS (
    SELECT 1
    FROM public.chat_members AS cm
    WHERE cm.chat_id::text = (storage.foldername(objects.name))[1]
      AND cm.user_id = (SELECT auth.uid())
  )
);

-- Clients only need to update participant status and timestamps.
-- Prevent changing call_id, user_id, or invited_at through the REST API.
REVOKE UPDATE ON TABLE public.group_call_participants FROM PUBLIC, anon, authenticated;
GRANT UPDATE (status, joined_at, left_at)
ON TABLE public.group_call_participants
TO authenticated;

-- A viewer may refresh their own view timestamp only while they are
-- still entitled to see the story; they cannot reassign a view to a
-- story whose audience does not include them.
DROP POLICY IF EXISTS story_views_update_own ON public.story_views;
CREATE POLICY story_views_update_own
ON public.story_views
FOR UPDATE
TO authenticated
USING (
  viewer_id = (SELECT auth.uid())
  AND private.can_view_story(story_id, (SELECT auth.uid()))
)
WITH CHECK (
  viewer_id = (SELECT auth.uid())
  AND private.can_view_story(story_id, (SELECT auth.uid()))
);
