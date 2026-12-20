-- Load after minimal.sql. The category join alone exceeds the report limit.
INSERT INTO content_label (labelid, contentid)
SELECT 1, 101 FROM SYSTEM_RANGE(1, 19999);
