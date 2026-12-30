package org.greenplum.pxf.api.examples;

import org.greenplum.pxf.api.OneRow;
import org.greenplum.pxf.api.model.RequestContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class DemoFileWritableAccessorTest {

    @TempDir
    Path root;

    private Path directory;
    private RequestContext context;

    @BeforeEach
    public void setup() {
        directory = root.resolve("pxf");
        context = new RequestContext();
        context.setTransactionId("xid");
        context.setSegmentId(1);
    }

    @Test
    public void testWrite() throws Exception {
        DemoFileWritableAccessor accessor = accessor(directory.toString());
        accessor.openForWrite();
        accessor.writeNextObject(new OneRow("data\n".getBytes()));
        accessor.closeForWrite();
        assertArrayEquals("data\n".getBytes(), Files.readAllBytes(directory.resolve("xid_1")));

        assertThrows(FileAlreadyExistsException.class, () -> accessor(directory + "/").openForWrite());
    }

    @ParameterizedTest
    @ValueSource(strings = {"other", "pxf/sub", "pxf/../other", "pxf2", ""})
    public void testOtherDirectoryIsRefused(String name) {
        Exception e = assertThrows(IllegalArgumentException.class, () -> accessor(root + "/" + name).openForWrite());
        assertEquals("Demo accessor can write only to '" + directory + "'", e.getMessage());
        assertFalse(Files.exists(root.resolve("other")));
        assertFalse(Files.exists(directory));
    }

    @Test
    public void testDefaultDirectory() {
        DemoFileWritableAccessor accessor = new DemoFileWritableAccessor();
        context.setDataSource(directory.toString());
        accessor.setRequestContext(context);
        Exception e = assertThrows(IllegalArgumentException.class, accessor::openForWrite);
        assertEquals("Demo accessor can write only to '/tmp/pxf'", e.getMessage());
    }

    @Test
    public void testSymbolicLinkIsRefused() throws Exception {
        Path target = Files.createDirectory(root.resolve("target"));
        Files.createSymbolicLink(directory, target);
        assertThrows(IOException.class, () -> accessor(directory.toString()).openForWrite());
        assertFalse(Files.exists(target.resolve("xid_1")));
    }

    private DemoFileWritableAccessor accessor(String dataSource) {
        DemoFileWritableAccessor accessor = new DemoFileWritableAccessor(directory);
        context.setDataSource(dataSource);
        accessor.setRequestContext(context);
        return accessor;
    }
}
