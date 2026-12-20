-- Load after properties.sql; only the per-space Bandana read exceeds its cap.
INSERT INTO bandana (bandanacontext, bandanakey)
SELECT 'DOC', 'bulk.bandana.' || LPAD(CAST(series.n AS VARCHAR), 4, '0')
FROM SYSTEM_RANGE(1, 1001) series(n);
