-- CON-17: dev-only data reset, approved for CON-17.
-- Existing groups have no admin passphrase, so the new NOT NULL column cannot be
-- backfilled. Clear the dev data before adding it. No production data exists yet.

-- Delete events first: events.created_by -> members is ON DELETE RESTRICT and could
-- otherwise block the cascade that runs when groups are deleted.
delete from events;
delete from groups;

alter table groups add column admin_passphrase_hash varchar(255) not null;

create unique index uq_members_group_name_lower on members (group_id, lower(display_name));
