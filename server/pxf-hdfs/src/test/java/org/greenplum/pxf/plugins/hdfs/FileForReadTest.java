package org.greenplum.pxf.plugins.hdfs;

import org.apache.hadoop.conf.Configuration;
import org.apache.hadoop.fs.Path;
import org.greenplum.pxf.api.error.PxfRuntimeException;
import org.greenplum.pxf.api.model.Accessor;
import org.greenplum.pxf.api.model.Fragment;
import org.greenplum.pxf.api.model.RequestContext;
import org.greenplum.pxf.plugins.hdfs.avro.AvroSchemaFileReaderFactory;
import org.greenplum.pxf.plugins.hdfs.avro.AvroUtilities;
import org.greenplum.pxf.plugins.hdfs.orc.ORCVectorizedAccessor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests that files are opened for a read only if they are under pxf.fs.basePath
 */
public class FileForReadTest {

    private static final String OUTSIDE = "the provided path is invalid. It refers to files outside of the base path configured for the server";
    private static final String OTHER_FILESYSTEM = "the provided path is invalid. It does not refer to the filesystem configured for the server";

    private RequestContext context;
    private Configuration configuration;

    @BeforeEach
    public void setup() {
        configuration = new Configuration();
        context = new RequestContext();
        context.setConfig("default");
        context.setUser("test-user");
        context.setRequestType(RequestContext.RequestType.READ_BRIDGE);
        context.setConfiguration(configuration);
    }

    @ParameterizedTest
    @CsvSource({
            // default filesystem, profile scheme, base path, file
            "file:///, file, /data/share, file:/data/share/a.txt",
            "file:///, file, /data/share, file:///data/share/sub/a.txt",
            "file:///, , /data/share, /data/share/a.txt",
            "file:///, file, /, file:/data/a.txt",
            "hdfs://nn:8020, hdfs, , hdfs://nn:8020/data/a.txt",
            "hdfs://nn:8020, hdfs, data/share, hdfs://nn:8020/data/share/a.txt",
            "hdfs://nn:8020, , data/share, /data/share/a.txt",
            "file:///, s3a, , s3a://bucket/a.txt",
            "file:///, s3a, /, s3a://bucket/a.txt",
            "file:///, s3a, bucket, s3a://bucket/a.txt",
            "file:///, s3a, bucket/share, s3a://bucket/share/a.txt",
            "file:///, s3a, /bucket/share/, s3a://bucket/share/a.txt",
            "s3a://bucket, s3a, share, s3a://bucket/share/a.txt",
            // the filesystem for s3 reports its files with s3a
            "file:///, s3, bucket/share, s3a://bucket/share/a.txt",
            "abfss://c@a.net, abfss, share, abfss://c@a.net/share/a.txt",
            "xyz://host, xyz, share, xyz://host/share/a.txt",
            "file:///, xyz, host/share, xyz://host/share/a.txt",
    })
    public void testAllowed(String defaultFS, String scheme, String basePath, String file) {
        configure(defaultFS, scheme, basePath, file);
        assertEquals(new Path(file), HcfsType.getFileForRead(context));
    }

    @ParameterizedTest
    @CsvSource({
            "file:///, file, /data/share, file:/data/admin/a.txt",
            "file:///, file, /data/share, /data/admin/a.txt",
            "file:///, , /data/share, /data/share2/a.txt",
            "hdfs://nn:8020, hdfs, data/share, hdfs://nn:8020/data/a.txt",
            "file:///, s3a, bucket/share, s3a://bucket/a.txt",
    })
    public void testOutsideOfBasePath(String defaultFS, String scheme, String basePath, String file) {
        configure(defaultFS, scheme, basePath, file);
        assertRefused(OUTSIDE);
    }

    @ParameterizedTest
    @CsvSource({
            "hdfs://nn:8020, hdfs, , file:/data/a.txt",
            "hdfs://nn:8020, hdfs, , hdfs://other:8020/data/a.txt",
            "hdfs://nn:8020, hdfs, , http://host/a.txt",
            "file:///, s3a, , file:/data/a.txt",
            "file:///, s3a, , /data/a.txt",
            "file:///, s3a, bucket, s3a://other/a.txt",
            "file:///, xyz, , file:/data/a.txt",
            "file:///, file, /data/share, unknown://host/data/share/a.txt",
    })
    public void testOtherFileSystem(String defaultFS, String scheme, String basePath, String file) {
        configure(defaultFS, scheme, basePath, file);
        assertRefused(OTHER_FILESYSTEM);
    }

    @ParameterizedTest
    @ValueSource(strings = {"file:/data/a.txt", "/data/a.txt"})
    public void testLocalFileNeedsBasePath(String file) {
        configure("file:///", null, null, file);
        assertRefused("invalid configuration for server 'null'");
    }

    @Test
    public void testAccessors() {
        configure("file:///", "file", "/data/share", "/data/admin/a.txt");
        AvroUtilities avroUtilities = new AvroUtilities();
        avroUtilities.setSchemaFileReaderFactory(new AvroSchemaFileReaderFactory());
        List<Accessor> accessors = Arrays.asList(new LineBreakAccessor(), new QuotedLineBreakAccessor(), new SequenceFileAccessor(),
                new AvroFileAccessor(avroUtilities), new ParquetFileAccessor(), new ORCVectorizedAccessor());
        for (Accessor accessor : accessors) {
            Exception e = assertThrows(PxfRuntimeException.class, () -> {
                accessor.setRequestContext(context);
                accessor.afterPropertiesSet();
                accessor.openForRead();
            }, accessor.getClass().getSimpleName());
            assertEquals(OUTSIDE, e.getMessage());
        }
        // resolvers can obtain the schema without the accessor
        Exception e = assertThrows(RuntimeException.class, () -> avroUtilities.obtainSchema(context, HcfsType.FILE));
        assertEquals(OUTSIDE, e.getCause().getMessage());
    }

    @Test
    public void testFileFragmenterNameUnderBasePathWithEscapedCharacter(@TempDir java.nio.file.Path directory) throws Exception {
        java.nio.file.Path share = Files.createDirectories(directory.resolve("my share"));
        Files.createFile(Files.createDirectories(share.resolve("dir")).resolve("a.csv"));
        Files.createFile(Files.createDirectories(directory.resolve("my shared")).resolve("b.csv"));
        configure("file:///", "file", share.toString(), "dir");

        // the fragmenter names a fragment with the URI of the file, where a space is %20
        String name = getFileFragmentName();
        assertTrue(name.endsWith("/my%20share/dir/a.csv"), name);

        // an accessor that reads the name as a URI passes the decoded file
        Path file = HcfsType.getFileForRead(context, new Path(URI.create(name)));
        assertEquals(share.resolve("dir/a.csv").toString(), file.toUri().getPath());

        Path other = new Path(URI.create(name.replace("/my%20share/dir/a.csv", "/my%20shared/b.csv")));
        Exception e = assertThrows(PxfRuntimeException.class, () -> HcfsType.getFileForRead(context, other));
        assertEquals(OUTSIDE, e.getMessage());
    }

    private String getFileFragmentName() throws Exception {
        HdfsFileFragmenter fragmenter = new HdfsFileFragmenter();
        fragmenter.setRequestContext(context);
        fragmenter.afterPropertiesSet();
        List<Fragment> fragments = fragmenter.getFragments();
        assertEquals(1, fragments.size());
        return fragments.get(0).getSourceName();
    }

    private void configure(String defaultFS, String scheme, String basePath, String file) {
        configuration.set("fs.defaultFS", defaultFS);
        configuration.set("fs.s3.impl", "org.apache.hadoop.fs.RawLocalFileSystem");
        configuration.set("fs.s3a.impl", "org.apache.hadoop.fs.RawLocalFileSystem");
        if (basePath != null) {
            configuration.set("pxf.fs.basePath", basePath);
        }
        context.setProfileScheme(scheme);
        context.setDataSource(file);
    }

    private void assertRefused(String message) {
        Exception e = assertThrows(PxfRuntimeException.class, () -> HcfsType.getFileForRead(context));
        assertEquals(message, e.getMessage());
    }
}
