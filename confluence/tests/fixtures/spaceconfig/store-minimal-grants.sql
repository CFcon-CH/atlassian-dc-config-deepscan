-- Load after minimal.sql and permissions-schema.sql. Exercise each administrator name source.
INSERT INTO user_mapping VALUES ('u2', 'fixture-mapped');
CREATE TABLE cwd_user (lower_user_name VARCHAR, display_name VARCHAR);
INSERT INTO cwd_user VALUES ('fixture-editor', 'Editor Display');
INSERT INTO spaces (spaceid, spacekey, spacename, spacetype, spacestatus)
VALUES (22, 'ARCH', 'Other space', 'global', 'ARCHIVED'), (23, NULL, 'No key', 'global', 'CURRENT');
INSERT INTO spacepermissions (permid, spaceid, permtype, permgroupname, permusername)
VALUES (1, 11, 'SETSPACEPERMISSIONS', 'fixture-admins', NULL),
       (2, 11, 'SETSPACEPERMISSIONS', NULL, 'u1'),
       (3, 11, 'SETSPACEPERMISSIONS', NULL, 'u2'),
       (4, 11, 'SETSPACEPERMISSIONS', NULL, 'deleted-user-key'),
       (5, 11, 'SETSPACEPERMISSIONS', NULL, NULL),
       (6, 11, 'VIEWSPACE', 'not-an-admin', NULL),
       (7, 22, 'SETSPACEPERMISSIONS', 'other-admins', NULL);
