-- Load after permissions-schema.sql and permissions.sql. The grant ID read fails without hiding the space.
ALTER TABLE spacepermissions RENAME TO legacy_spacepermissions;
ALTER TABLE legacy_spacepermissions ADD COLUMN legacy_id VARCHAR DEFAULT 'not numeric';
CREATE VIEW spacepermissions AS
    SELECT CAST(legacy_id AS BIGINT) AS permid, spaceid, permtype, permgroupname, permusername,
           permalluserssubject, creator, creationdate, lastmodifier, lastmoddate
    FROM legacy_spacepermissions;
