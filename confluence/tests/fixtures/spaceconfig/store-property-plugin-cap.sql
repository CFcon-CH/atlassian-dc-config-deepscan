-- Load after properties.sql; only the per-space plugin settings read exceeds its cap.
INSERT INTO plugin_setting (namespace, setting_key, setting_value)
SELECT 'DOC', 'bulk.plugin.' || LPAD(CAST(series.n AS VARCHAR), 4, '0'), 'kept plugin value'
FROM SYSTEM_RANGE(1, 1001) series(n);
