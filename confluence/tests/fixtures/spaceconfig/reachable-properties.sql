CREATE TABLE contentproperties (contentid BIGINT, propertyname VARCHAR);
UPDATE spaces SET spacedescid = 101 WHERE spacekey = 'DOC';
INSERT INTO contentproperties VALUES (101, 'property-name'), (102, 'unrelated-name');
