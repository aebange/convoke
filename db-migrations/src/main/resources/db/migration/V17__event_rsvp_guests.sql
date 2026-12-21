-----------------------------------------------------------------------------
-- Filename:  V17__event_rsvp_guests.sql
-----------------------------------------------------------------------------

alter table event_rsvps
    add column guest_count integer not null default 0,
    add column updated_at timestamptz not null default now();

alter table event_rsvps
    add constraint ck_event_rsvps_guest_count check (guest_count between 0 and 10),
    add constraint ck_event_rsvps_not_going_guests check (status <> 'NOT_GOING' or guest_count = 0);
