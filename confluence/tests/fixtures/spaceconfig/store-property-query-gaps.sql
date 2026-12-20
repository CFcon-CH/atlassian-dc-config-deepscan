-- Load after properties.sql. Metadata is compatible, but selected legacy values cannot be projected.
ALTER TABLE bandana RENAME TO legacy_bandana;
CREATE VIEW bandana AS
    SELECT bandanacontext, CAST(bandanakey AS BIGINT) AS bandanakey FROM legacy_bandana;
ALTER TABLE contentproperties RENAME TO legacy_contentproperties;
INSERT INTO legacy_contentproperties VALUES (101, 'legacy.string', 'not numeric', NULL, NULL);
CREATE VIEW contentproperties AS
    SELECT contentid, propertyname, CAST(stringval AS BIGINT) AS stringval, longval, dateval
    FROM legacy_contentproperties;
