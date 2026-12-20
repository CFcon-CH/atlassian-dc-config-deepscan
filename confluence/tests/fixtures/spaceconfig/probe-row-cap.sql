INSERT INTO plugin_setting (namespace, setting_key)
SELECT 'DOC', 'key-' || LPAD(CAST(series.n AS VARCHAR), 2, '0')
FROM SYSTEM_RANGE(0, 25) series(n);