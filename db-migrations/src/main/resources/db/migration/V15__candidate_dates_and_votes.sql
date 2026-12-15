-- CON-29: candidate dates and date votes. A vote now references one of the event's
-- configured response options instead of a fixed YES/MAYBE/NO text value.
alter table event_dates add column added_by_member_id integer null;

alter table event_dates
    add constraint fk_event_dates_added_by_member_id
    foreign key (added_by_member_id) references members(id) on delete set null;

alter table events add column default_date_id integer null;

alter table events
    add constraint fk_events_default_date_id
    foreign key (default_date_id) references event_dates(id) on delete set null;

delete from event_date_votes;

alter table event_date_votes add column option_id integer null;

alter table event_date_votes
    add constraint fk_event_date_votes_option_id
    foreign key (option_id) references event_vote_options(id) on delete cascade;

alter table event_date_votes drop constraint ck_event_date_votes_vote;
alter table event_date_votes drop column vote;
alter table event_date_votes alter column option_id set not null;

create index ix_event_date_votes_option_id on event_date_votes(option_id);

comment on column event_dates.added_by_member_id is 'The member who added this candidate date, if known';
comment on column events.default_date_id is 'The proposer preferred candidate date used as the voting default';
comment on column event_date_votes.option_id is 'The response option chosen for this date by the member';
