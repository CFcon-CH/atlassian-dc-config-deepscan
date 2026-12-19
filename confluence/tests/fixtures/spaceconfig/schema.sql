-- Base schema for the process-local H2 SpaceConfig fixture.
CREATE TABLE spaces (
    spaceid BIGINT, spacekey VARCHAR, spacename VARCHAR, spacetype VARCHAR,
    spacestatus VARCHAR, spacedescid BIGINT, homepage BIGINT, creator VARCHAR,
    creationdate TIMESTAMP, lastmodifier VARCHAR, lastmoddate TIMESTAMP
);
CREATE TABLE user_mapping (user_key VARCHAR, username VARCHAR);
