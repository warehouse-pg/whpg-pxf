-- @description query01 for JDBC FORMAT 'TEXT' reads, where the table format is not sent
SET timezone='utc';

SELECT t1, bin FROM pxf_jdbc_text_format ORDER BY t1;

-- every column must match the FORMAT 'CUSTOM' table over the same source
SELECT count(*) AS text_minus_custom FROM (SELECT * FROM pxf_jdbc_text_format EXCEPT SELECT * FROM pxf_jdbc_single_fragment) x;

SELECT count(*) AS custom_minus_text FROM (SELECT * FROM pxf_jdbc_single_fragment EXCEPT SELECT * FROM pxf_jdbc_text_format) x;

-- bytea values whose bytes depend on the hex prefix's escaping, against the native table
SELECT id, coalesce(encode(bin, 'hex'), 'null') AS bin_hex FROM pxf_jdbc_text_format_bytea ORDER BY id;

SELECT count(*) AS text_minus_native FROM (SELECT * FROM pxf_jdbc_text_format_bytea EXCEPT SELECT * FROM gpdb_bytea_text_format) x;

SELECT count(*) AS native_minus_text FROM (SELECT * FROM gpdb_bytea_text_format EXCEPT SELECT * FROM pxf_jdbc_text_format_bytea) x;
