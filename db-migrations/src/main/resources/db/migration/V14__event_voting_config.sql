-- CON-28: per-event voting configuration. A non-null voting_cutoff means the
-- event has voting; otherwise the event has no voting (null config). Response
-- options are ordered rows per event; defaults are Yes and No. The cutoff
-- being in the future is a service rule, not a database rule, so stored rows
-- stay valid as time passes.
alter table events add column voting_cutoff        timestamptz     null;
alter table events add column resolution_mode      varchar(10)     not null    default 'AUTOMATIC';
alter table events add column members_can_add_dates boolean        not null    default true;

alter table events
    add constraint ck_events_resolution_mode
    check (resolution_mode in ('AUTOMATIC', 'MANUAL'));

alter table events
    add constraint ck_events_voting_shape
    check (voting_cutoff is not null
        or (resolution_mode = 'AUTOMATIC'
            and members_can_add_dates = true));

comment on column events.voting_cutoff         is 'Deadline for date votes; non-null means the event has a voting configuration';
comment on column events.resolution_mode       is 'How voting ends: AUTOMATIC or MANUAL; defaults to AUTOMATIC';
comment on column events.members_can_add_dates is 'Whether members other than the proposer can add candidate dates; defaults to true';

create table event_vote_options
(
    id          integer     not null    default nextval('seq_table_ids'),
    event_id    integer     not null,
    label       varchar(40) not null,
    position    integer     not null,

    primary key (id),
    constraint fk_event_vote_options_event_id
        foreign key (event_id) references events(id) on delete cascade,
    constraint uq_event_vote_options_position
        unique (event_id, position)
);
comment on table event_vote_options is 'Ordered per-event response options for date voting; defaults are Yes and No';
comment on column event_vote_options.label is 'Vote response label, at most 40 characters, unique per event ignoring case';
comment on column event_vote_options.position is 'Display order of the response option within the event';

create unique index uq_event_vote_options_label
    on event_vote_options (event_id, lower(label));
