UPDATE spaces SET spacedescid = 101 WHERE spacekey = 'DOC';
CREATE TABLE plugin_setting (namespace VARCHAR, setting_key VARCHAR, setting_value VARCHAR);
INSERT INTO plugin_setting VALUES
    ('DOC', 'view.mode', 'grid'),
    ('app:DOC', 'api.token', 'synthetic-hidden-value'),
    ('OTHER', 'ignored.key', 'hidden');
CREATE TABLE bandana (bandanacontext VARCHAR, bandanakey VARCHAR);
INSERT INTO bandana VALUES ('DOC', 'view.mode'), ('DOC', 'layout.name');
CREATE TABLE contentproperties (contentid BIGINT, propertyname VARCHAR, stringval VARCHAR, longval BIGINT, dateval TIMESTAMP);
INSERT INTO contentproperties VALUES (101, 'item.count', NULL, 3, NULL);
INSERT INTO contentproperties VALUES (101, 'item.reviewed', NULL, NULL, TIMESTAMP '2026-03-01 12:30:00');
INSERT INTO contentproperties VALUES (101, 'item.empty', NULL, NULL, NULL);
