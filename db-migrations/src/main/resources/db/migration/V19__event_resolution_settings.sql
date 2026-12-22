-----------------------------------------------------------------------------
-- Filename:  V19__event_resolution_settings.sql
-- CON-52: per-event resolution settings (consensus rule, early end, tie-break).
-----------------------------------------------------------------------------

alter table events add column consensus_rule    varchar(20) not null default 'MOST_VOTES';
alter table events add column early_end_enabled boolean     not null default true;
alter table events add column tie_break         varchar(20) not null default 'EARLIEST';

alter table events drop constraint ck_events_resolution_method;

alter table events
    add constraint ck_events_resolution_method
    check (resolution_method is null
        or resolution_method in ('SINGLE_DATE', 'CONSENSUS', 'CUTOFF', 'NO_VOTES', 'MANUAL', 'NO_CONSENSUS'));

alter table events
    add constraint ck_events_consensus_rule
    check (consensus_rule in ('MOST_VOTES', 'ALL_YES'));

alter table events
    add constraint ck_events_tie_break
    check (tie_break in ('EARLIEST', 'LATEST'));

alter table events drop constraint ck_events_voting_shape;

alter table events
    add constraint ck_events_voting_shape
    check (voting_cutoff is not null
        or (resolution_mode = 'AUTOMATIC'
            and members_can_add_dates = true
            and consensus_rule = 'MOST_VOTES'
            and early_end_enabled = true
            and tie_break = 'EARLIEST'));

comment on column events.consensus_rule    is 'How a voting event picks a winner at cutoff: MOST_VOTES or ALL_YES';
comment on column events.early_end_enabled is 'Whether automatic voting ends early when every member can make a date';
comment on column events.tie_break         is 'How tied dates are ordered: EARLIEST or LATEST';
