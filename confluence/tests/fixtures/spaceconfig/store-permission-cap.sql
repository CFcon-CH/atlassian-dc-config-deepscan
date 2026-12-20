-- Load after permissions-schema.sql. Insert in reverse order, with grant ID breaking ties.
INSERT INTO spacepermissions (permid, spaceid, permtype, permgroupname, creator)
SELECT 2002 - series.n, 11, 'VIEWSPACE', 'fixture-readers', 'u1'
FROM SYSTEM_RANGE(1, 2001) series(n);
-- Smaller ID: it would displace the last real grant if the query lost its space predicate.
INSERT INTO spacepermissions (permid, spaceid, permtype, permgroupname)
VALUES (0, 22, 'VIEWSPACE', 'fixture-readers');
