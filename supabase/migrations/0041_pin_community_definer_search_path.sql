-- Pin SECURITY DEFINER community functions to an empty search_path.
-- Their relation references are already schema-qualified; built-ins resolve
-- from pg_catalog. This prevents caller-controlled search_path resolution.

ALTER FUNCTION public.create_community_invite(uuid, integer, integer)
  SET search_path = '';

ALTER FUNCTION public.is_community_admin(uuid)
  SET search_path = '';

ALTER FUNCTION public.is_community_owner(uuid)
  SET search_path = '';

ALTER FUNCTION public.redeem_community_invite(uuid)
  SET search_path = '';
