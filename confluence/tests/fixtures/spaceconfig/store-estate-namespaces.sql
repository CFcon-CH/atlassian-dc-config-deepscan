-- The Bandana persister stores ConfluenceBandanaContext's non-null key verbatim.
-- ARCH: is an app context with no space suffix; it must not count for space ARCH.
CREATE TABLE bandana (bandanacontext VARCHAR NOT NULL, bandanakey VARCHAR NOT NULL);
INSERT INTO bandana VALUES ('ARCH:', 'fixture.context.setting'), ('DOC', 'fixture.space.setting');
CREATE TABLE plugin_setting (namespace VARCHAR NOT NULL, setting_key VARCHAR NOT NULL, setting_value VARCHAR);
INSERT INTO plugin_setting VALUES ('fixture:DOC', 'fixture.namespaced.setting', 'configured');
