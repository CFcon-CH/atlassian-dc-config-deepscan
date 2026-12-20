-- Load after base schema and space fixture to simulate an incompatible details catalogue.
ALTER TABLE user_mapping DROP COLUMN username;
