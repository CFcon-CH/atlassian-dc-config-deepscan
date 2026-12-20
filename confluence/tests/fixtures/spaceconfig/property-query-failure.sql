-- The view exposes all expected columns, but a legacy value causes a read-time conversion error.
CREATE TABLE legacy_plugin_setting (namespace VARCHAR, setting_key VARCHAR, stored_value VARCHAR);
INSERT INTO legacy_plugin_setting VALUES ('DOC', 'legacy.value', 'not numeric');
CREATE VIEW plugin_setting AS
    SELECT namespace, setting_key, CAST(stored_value AS BIGINT) AS setting_value
    FROM legacy_plugin_setting;
CREATE TABLE bandana (bandanacontext VARCHAR, bandanakey VARCHAR);
INSERT INTO bandana VALUES ('DOC', 'readable.key');
CREATE TABLE contentproperties (contentid BIGINT, propertyname VARCHAR, stringval VARCHAR, longval BIGINT, dateval TIMESTAMP);
