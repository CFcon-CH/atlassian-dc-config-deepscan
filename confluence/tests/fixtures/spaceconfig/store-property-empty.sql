-- Load after properties.sql to keep all three compatible stores but measure an empty result.
DELETE FROM plugin_setting;
DELETE FROM bandana;
DELETE FROM contentproperties;
