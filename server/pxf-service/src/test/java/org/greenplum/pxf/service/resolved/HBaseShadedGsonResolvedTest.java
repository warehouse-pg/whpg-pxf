package org.greenplum.pxf.service.resolved;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The server's runtime classpath (what goes into the PXF server jar) can turn
 * an HBase Scan into JSON: hbase-shaded-gson is there. HBase's classes are
 * pxf-hbase's runtime dependencies, not this module's compile ones, hence the
 * reflection. Called twice: without the jar the second call fails differently
 * ("Could not initialize class JsonMapper").
 */
public class HBaseShadedGsonResolvedTest {

    @Test
    public void hbaseScanTurnsIntoJsonOnTheServerClasspath() throws Exception {
        Class<?> scan = Class.forName("org.apache.hadoop.hbase.client.Scan");
        for (int i = 0; i < 2; i++) {
            Object json = scan.getMethod("toJSON").invoke(scan.getDeclaredConstructor().newInstance());
            assertTrue(json instanceof String && ((String) json).contains("\"caching\""), "not a Scan's JSON: " + json);
        }
    }
}
