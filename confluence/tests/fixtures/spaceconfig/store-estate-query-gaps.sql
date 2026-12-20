-- Load after estate.sql, minimal.sql and properties.sql. All three views expose compatible catalogues.
ALTER TABLE label RENAME TO legacy_label;
INSERT INTO legacy_label VALUES (4, 'bad legacy row', 'non-numeric');
CREATE VIEW label AS
    SELECT CAST(name AS BIGINT) AS labelid, name, namespace FROM legacy_label;
ALTER TABLE custom_stylesheet RENAME TO legacy_custom_stylesheet;
CREATE VIEW custom_stylesheet AS
    SELECT CAST(namespace AS BIGINT) AS namespace, css_content FROM legacy_custom_stylesheet;
ALTER TABLE plugin_setting RENAME TO legacy_plugin_setting;
CREATE VIEW plugin_setting AS
    SELECT CAST(namespace AS BIGINT) AS namespace, setting_key, setting_value FROM legacy_plugin_setting;
