-- A stored rich-text body can contain markup but no visible description.
UPDATE bodycontent SET body = '<p>&nbsp;</p>' WHERE contentid = 101;
