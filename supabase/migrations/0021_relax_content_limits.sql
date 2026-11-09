-- 0021_relax_content_limits
-- Keep app-side and database validation aligned with the supported UI limits.

alter table public.profiles
    drop constraint if exists profiles_display_name_check;

alter table public.profiles
    add constraint profiles_display_name_check
    check (char_length(display_name) between 1 and 80);

alter table public.profiles
    drop constraint if exists profiles_username_format_check;

alter table public.profiles
    add constraint profiles_username_format_check
    check (username ~ '^[A-Za-z0-9_]{3,32}$');

alter table public.community_messages
    drop constraint if exists community_messages_body_check;

alter table public.community_messages
    add constraint community_messages_body_check
    check (char_length(trim(body)) between 1 and 10000);

update storage.buckets
set file_size_limit = 52428800
where id = 'chat-media';
