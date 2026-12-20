-- Load after estate.sql. The core aggregate cannot operate on the legacy permission type.
ALTER TABLE spacepermissions RENAME TO legacy_spacepermissions;
CREATE VIEW spacepermissions AS
    SELECT spaceid, CAST(permtype AS BIGINT) AS permtype, permgroupname, permusername, permalluserssubject
    FROM legacy_spacepermissions;
