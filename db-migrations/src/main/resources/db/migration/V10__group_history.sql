------------------------------------------------------------------------------
-- Filename:  V10__group_history.sql
-- CON-23: member-facing group activity history.
------------------------------------------------------------------------------

create table group_history
(
    id                  integer         not null    default nextval('seq_table_ids'),
    group_id            integer         not null,
    actor_member_id     integer,
    actor_name          varchar(50)     not null,
    action              varchar(64)     not null,
    details             text,
    created_at          timestamp       not null    default now(),

    primary key (id),
    constraint fk_group_history_group_id
        foreign key (group_id) references groups(id) on delete cascade,
    constraint fk_group_history_actor_member_id
        foreign key (actor_member_id) references members(id) on delete set null,
    constraint ck_group_history_action_not_blank check (trim(action) <> ''),
    constraint ck_group_history_actor_name_not_blank check (trim(actor_name) <> '')
);
comment on table group_history is 'Member-facing activity history for a group. Entries snapshot the acting member name and never store secrets';

create index ix_group_history_group_created
    on group_history(group_id, created_at desc, id desc);
