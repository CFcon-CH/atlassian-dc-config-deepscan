-- Load after properties.sql. Its three distinct namespaces plus 4,998 exceed the estate limit.
INSERT INTO plugin_setting (namespace, setting_key)
SELECT 'fixture:' || CAST(series.n AS VARCHAR), 'estate.setting'
FROM SYSTEM_RANGE(1, 4998) series(n);
