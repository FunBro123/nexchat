-- Break the recursive RLS dependency between communities and community_members.
-- The old membership SELECT policy queried communities directly; the communities
-- SELECT policy also queried community_members, causing PostgreSQL 42P17.
CREATE OR REPLACE FUNCTION public.is_community_public(p_community_id uuid)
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
      AND c.visibility = 'public'
  );
$function$;

REVOKE ALL ON FUNCTION public.is_community_public(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.is_community_public(uuid) TO authenticated;

DROP POLICY IF EXISTS "Visible community memberships" ON public.community_members;
CREATE POLICY "Visible community memberships"
ON public.community_members
FOR SELECT
TO authenticated
USING (
  user_id = (SELECT auth.uid())
  OR public.is_community_admin(community_id)
  OR public.is_community_public(community_id)
);
