------------------------------------------------------------------------------
-- Filename:  V16__event_resolution.sql
-- CON-30: event vote resolution metadata.
------------------------------------------------------------------------------

alter table events add column confirmed_at        timestamptz   null;
alter table events add column resolution_method  varchar(20)   null;

-- Existing confirmed events were single-date events that bypassed voting.
update events
set resolution_method = 'SINGLE_DATE',
    confirmed_at = created_at
where status = 'CONFIRMED'
  and resolution_method is null
  and confirmed_at is null;

alter table events
    add constraint ck_events_resolution_method
    check (resolution_method is null
        or resolution_method in ('SINGLE_DATE', 'CONSENSUS', 'CUTOFF', 'NO_VOTES', 'MANUAL'));

alter table events
    add constraint ck_events_resolution_fields
    check ((confirmed_date_id is null and confirmed_at is null and resolution_method is null)
        or (confirmed_date_id is not null and confirmed_at is not null and resolution_method is not null));

comment on column events.confirmed_at is 'When the event date was locked, via voting resolution or manual confirmation';
comment on column events.resolution_method is 'How the confirmed date was chosen: SINGLE_DATE, CONSENSUS, CUTOFF, NO_VOTES, or MANUAL';
