CREATE TABLE plugin_setting (namespace VARCHAR, setting_key VARCHAR);
INSERT INTO plugin_setting VALUES ('DOC', 'layout'), ('example:DOC', 'mode'), ('OTHER', 'ignore');
CREATE TABLE spacepermissions (
    spaceid BIGINT, permtype VARCHAR, permgroupname VARCHAR, permusername VARCHAR,
    permalluserssubject VARCHAR, creator VARCHAR, creationdate TIMESTAMP
);
INSERT INTO spacepermissions VALUES
    (11, 'VIEWSPACE', 'readers', NULL, NULL, 'u1', TIMESTAMP '2026-01-02 12:00:00'),
    (NULL, 'USECONFLUENCE', 'ignored-global', NULL, NULL, NULL, NULL);
-- contentproperties is intentionally absent: this is a partial catalogue.
