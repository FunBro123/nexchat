-- Fix recursive RLS evaluation for community joins and prevent self-assigned privileges.
-- The helper reads the community row as its owner, avoiding the reciprocal
-- communities/community_members policies. It is not exposed through the Data API.

CREATE OR REPLACE FUNCTION private.can_join_community(p_community_id uuid)
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = ''
AS $function$
  SELECT EXISTS (
    SELECT 1
    FROM public.communities AS c
    WHERE c.id = p_community_id
      AND (
        c.visibility = 'public'
        OR c.owner_id = (SELECT auth.uid())
      )
  );
$function$;

REVOKE ALL ON FUNCTION private.can_join_community(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION private.can_join_community(uuid) TO authenticated;

DROP POLICY IF EXISTS "Join public communities or own community"
ON public.community_members;

CREATE POLICY "Join public communities or own community"
ON public.community_members
FOR INSERT
TO authenticated
WITH CHECK (
  user_id = (SELECT auth.uid())
  AND private.can_join_community(community_id)
  AND (
    role = 'member'
    OR (
      role = 'owner'
      AND public.is_community_owner(community_id)
    )
  )
);
