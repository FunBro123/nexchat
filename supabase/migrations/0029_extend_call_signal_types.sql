alter table public.call_signals
  drop constraint if exists call_signals_signal_type_check;

alter table public.call_signals
  add constraint call_signals_signal_type_check
  check (signal_type in (
    'offer',
    'answer',
    'ice',
    'cancel',
    'reject',
    'busy',
    'hangup',
    'group_invite',
    'missed',
    'decline',
    'left'
  ));

create index if not exists call_signals_call_created_id_idx
  on public.call_signals (call_id, created_at asc, id asc);
