drop policy if exists story_views_update_own on public.story_views;
create policy story_views_update_own on public.story_views for update to authenticated
using (viewer_id=auth.uid())
with check (viewer_id=auth.uid());
