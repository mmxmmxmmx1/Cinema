-- V46 creates temporary character columns without an explicit collation.
-- MySQL applies the current schema default to those columns, so align it
-- before any migration with the utf8mb4_unicode_ci collation used by the
-- application tables. Omitting the database name targets the current schema.
ALTER DATABASE CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
