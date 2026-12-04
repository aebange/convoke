-- CON-39: bind each JWT to a random per-group session version so tokens can be
-- invalidated when credentials change, the group is renamed, the group is deleted,
-- or the database is reset and a group is recreated with the same id and name.
-- gen_random_uuid() is built into PostgreSQL 13, so no extension is required.
-- The volatile default fills every existing row with its own random value.
alter table groups add column session_version uuid not null default gen_random_uuid();

comment on column groups.session_version is 'Random per-group session version embedded in JWTs as the sv claim; rotated on credential changes and rename, invalidating previously issued tokens. Never exposed in DTOs or logs.';
