INSERT INTO spaces VALUES (22, 'ARCH', 'Archived', 'personal', 'ARCHIVED', NULL, NULL, NULL, NULL, NULL, NULL);
CREATE TABLE spacepermissions (
    spaceid BIGINT, permtype VARCHAR, permgroupname VARCHAR, permusername VARCHAR, permalluserssubject VARCHAR
);
INSERT INTO spacepermissions VALUES
    (11, 'VIEWSPACE', NULL, NULL, NULL),
    (NULL, 'SETSPACEPERMISSIONS', 'global-admins', NULL, NULL);
CREATE TABLE custom_stylesheet (namespace VARCHAR, css_content VARCHAR);
INSERT INTO custom_stylesheet VALUES ('DOC', 'p {}'), ('_GLOBAL', 'body {}');
