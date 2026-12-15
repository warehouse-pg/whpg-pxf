package org.greenplum.pxf.plugins.hbase.utilities;

import org.apache.hadoop.hbase.client.Scan;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HBase turns an Operation into JSON with its shaded Gson (hbase-shaded-gson),
 * for example when a scanner's close fails and ScannerCallable logs the scan.
 * Without that jar the first call throws NoClassDefFoundError: GsonBuilder and
 * every later one "Could not initialize class JsonMapper", so it is called twice.
 */
public class HBaseOperationJsonTest {

    @Test
    public void scanTurnsIntoJsonMoreThanOnce() throws Exception {
        for (int i = 0; i < 2; i++) {
            String json = new Scan().toJSON();
            assertTrue(json.startsWith("{") && json.contains("\"caching\""), "not a Scan's JSON: " + json);
            assertTrue(new Scan().toString().startsWith("{"), "Scan.toString() is not its JSON");
        }
    }
}
