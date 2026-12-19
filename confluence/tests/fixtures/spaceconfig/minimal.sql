UPDATE spaces SET spacedescid = 101 WHERE spacekey = 'DOC';
CREATE TABLE bodycontent (contentid BIGINT, body VARCHAR);
INSERT INTO bodycontent VALUES (101, '<p>Reference material</p>');
CREATE TABLE label (labelid BIGINT, name VARCHAR, namespace VARCHAR);
CREATE TABLE content_label (labelid BIGINT, contentid BIGINT);
INSERT INTO label VALUES (1, 'ops', 'team'), (2, 'favourite', 'my'), (3, 'docs', 'team');
INSERT INTO content_label VALUES (1, 101), (2, 101), (3, 101);
CREATE TABLE content (contentid BIGINT, spaceid BIGINT, contenttype VARCHAR, content_status VARCHAR, prevver BIGINT);
INSERT INTO content VALUES
    (101, 11, 'SPACEDESCRIPTION', 'current', NULL),
    (201, 11, 'PAGE', 'current', NULL),
    (202, 11, 'PAGE', 'current', 201),
    (203, 11, 'PAGE', 'draft', NULL);
