-- Load after properties.sql. Its two baseline rows share one context, so this makes 5,001.
INSERT INTO bandana (bandanacontext, bandanakey)
SELECT 'fixture:' || CAST(series.n AS VARCHAR), 'estate.setting'
FROM SYSTEM_RANGE(1, 5000) series(n);
