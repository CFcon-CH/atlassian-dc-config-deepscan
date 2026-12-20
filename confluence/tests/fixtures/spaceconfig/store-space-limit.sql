-- Load after space.sql. Same names exercise the picker tie-break by space key.
INSERT INTO spaces (spaceid, spacekey, spacename, spacetype, spacestatus)
SELECT 100000 + series.n, 'L' || LPAD(CAST(20001 - series.n AS VARCHAR), 5, '0'),
       'Fixture space', 'global', 'CURRENT'
FROM SYSTEM_RANGE(1, 20000) series(n);
INSERT INTO spaces (spaceid, spacekey, spacename, spacetype, spacestatus)
VALUES (99999, 'ARCH-LIMIT', 'A would-sort-first archive', 'global', 'ARCHIVED');
