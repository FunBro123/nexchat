-- Speed up chronological message pagination and latest-message polling.
create index if not exists messages_chat_created_id_idx
  on public.messages (chat_id, created_at desc, id desc);
