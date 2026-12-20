-- Load after properties.sql; only the space-description property read exceeds its cap.
INSERT INTO contentproperties (contentid, propertyname, longval)
SELECT 101, 'bulk.content.' || LPAD(CAST(series.n AS VARCHAR), 4, '0'), series.n
FROM SYSTEM_RANGE(1, 1001) series(n);
