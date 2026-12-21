-- Merge overlapping permissive policies without changing their access rules.
-- This reduces repeated RLS policy evaluation for the affected actions.

DROP POLICY IF EXISTS "Admins remove regular members" ON public.community_members;
DROP POLICY IF EXISTS "Leave own community" ON public.community_members;
CREATE POLICY "Community members leave or admins remove members"
ON public.community_members
FOR DELETE
TO authenticated
USING (
  (
    user_id <> (SELECT auth.uid())
    AND (
      (role = 'member' AND public.is_community_admin(community_id))
      OR
      (role = 'admin' AND public.is_community_owner(community_id))
    )
  )
  OR
  (
    user_id = (SELECT auth.uid())
    AND role <> 'owner'
  )
);

DROP POLICY IF EXISTS "Chat peers can read E2EE public keys" ON public.e2ee_device_keys;
DROP POLICY IF EXISTS "Users manage own E2EE device keys" ON public.e2ee_device_keys;
CREATE POLICY "Users and chat peers can read E2EE device keys"
ON public.e2ee_device_keys
FOR SELECT
TO authenticated
USING (
  user_id = (SELECT auth.uid())
  OR EXISTS (
    SELECT 1
    FROM public.chat_members AS mine
    JOIN public.chat_members AS peer
      ON peer.chat_id = mine.chat_id
    WHERE mine.user_id = (SELECT auth.uid())
      AND peer.user_id = e2ee_device_keys.user_id
  )
);

DROP POLICY IF EXISTS "Caller can invite group call participants" ON public.group_call_participants;
DROP POLICY IF EXISTS "Members can join group calls" ON public.group_call_participants;
CREATE POLICY "Callers invite or members join group calls"
ON public.group_call_participants
FOR INSERT
TO authenticated
WITH CHECK (
  (
    EXISTS (
      SELECT 1
      FROM public.group_call_sessions AS s
      JOIN public.chat_members AS caller_member
        ON caller_member.chat_id = s.chat_id
       AND caller_member.user_id = (SELECT auth.uid())
      JOIN public.chat_members AS invited_member
        ON invited_member.chat_id = s.chat_id
       AND invited_member.user_id = group_call_participants.user_id
      WHERE s.call_id = group_call_participants.call_id
        AND s.caller_id = (SELECT auth.uid())
        AND s.status IN ('ringing', 'ongoing')
    )
  )
  OR
  (
    user_id = (SELECT auth.uid())
    AND EXISTS (
      SELECT 1
      FROM public.group_call_sessions AS s
      JOIN public.chat_members AS cm
        ON cm.chat_id = s.chat_id
      WHERE s.call_id = group_call_participants.call_id
        AND cm.user_id = (SELECT auth.uid())
        AND s.status IN ('ringing', 'ongoing')
    )
  )
);
