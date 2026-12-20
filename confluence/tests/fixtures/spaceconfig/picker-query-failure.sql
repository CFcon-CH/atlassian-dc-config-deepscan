-- The metadata advertises a valid shape, but the read fails on a legacy row.
CREATE TABLE legacy_spaces (spacekey VARCHAR, legacy_name VARCHAR, spacestatus VARCHAR);
INSERT INTO legacy_spaces VALUES ('DOC', 'Documentation', 'CURRENT');
CREATE VIEW spaces AS
    SELECT spacekey, CAST(legacy_name AS BIGINT) AS spacename, spacestatus
    FROM legacy_spaces;