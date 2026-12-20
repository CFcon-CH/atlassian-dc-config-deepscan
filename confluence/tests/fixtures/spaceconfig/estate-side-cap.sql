-- Each side query exceeds the estate report cap without inflating the core space list.
-- The classes of data are independent: an incomplete result must not render a zero for either column.
INSERT INTO label VALUES (4, 'overflow', 'team');
INSERT INTO content_label (labelid, contentid)
    SELECT 4, series.n FROM SYSTEM_RANGE(10000, 30000) series(n);
INSERT INTO custom_stylesheet (namespace, css_content)
    SELECT 'UNLISTED' || series.n, 'p {}' FROM SYSTEM_RANGE(10000, 30000) series(n);
