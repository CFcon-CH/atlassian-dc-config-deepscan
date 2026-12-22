-- The catalogue query finds this row, but reconciliation must ignore its blank key.
INSERT INTO spaces (spaceid, spacekey, spacename) VALUES (43, ' ', 'No usable key');