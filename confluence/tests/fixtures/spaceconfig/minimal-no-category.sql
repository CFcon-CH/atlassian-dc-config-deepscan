-- Keep the personal label, but remove the two space categories from the description.
DELETE FROM content_label WHERE contentid = 101 AND labelid IN (1, 3);

-- Confluence stores PageTemplate labellings in this same table with PAGETEMPLATEID,
-- leaving CONTENTID null. A team label on the template is not a space category.
CREATE TABLE pagetemplates (templateid BIGINT PRIMARY KEY, templatename VARCHAR NOT NULL);
INSERT INTO pagetemplates VALUES (301, 'Team runbook');
ALTER TABLE content_label ADD COLUMN pagetemplateid BIGINT REFERENCES pagetemplates(templateid);
INSERT INTO content_label (labelid, contentid, pagetemplateid) VALUES (3, NULL, 301);
