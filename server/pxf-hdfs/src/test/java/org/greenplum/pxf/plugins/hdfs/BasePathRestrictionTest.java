package org.greenplum.pxf.plugins.hdfs;

import org.apache.hadoop.conf.Configuration;
import org.apache.hadoop.fs.FileSystem;
import org.apache.hadoop.fs.Path;
import org.apache.hadoop.fs.RawLocalFileSystem;
import org.apache.hadoop.mapred.InvalidInputException;
import org.apache.hadoop.mapred.JobConf;
import org.greenplum.pxf.api.error.PxfRuntimeException;
import org.greenplum.pxf.api.model.Fragment;
import org.greenplum.pxf.api.model.RequestContext;
import org.greenplum.pxf.plugins.hdfs.utilities.BasePath;
import org.greenplum.pxf.plugins.hdfs.utilities.PxfInputFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests that the fragmenters do not return files outside of pxf.fs.basePath
 */
public class BasePathRestrictionTest {

    private static final String ERROR = "the provided path is invalid. It refers to files outside of the base path configured for the server";

    @TempDir
    java.nio.file.Path root;

    private Configuration configuration;
    private String profileScheme = "file";

    @BeforeEach
    public void setup() throws Exception {
        write("share/a.txt");
        write("share/sub/b.txt");
        write("share/sub/c.txt");
        write("share2/secret.txt");
        write("admin/secret.txt");
        write("hidden/.secret.txt");
        write("hidden/_secret.txt");
        Files.createDirectories(root.resolve("void"));
        configuration = new Configuration();
        configuration.set("pxf.fs.basePath", root.resolve("share").toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "admin/secret.txt",
            "admin",
            // a sibling directory that has the base path as the prefix of its name
            "share2/secret.txt",
            // the outcome must not depend on what exists outside of the base path
            "void/empty.txt",
            "void",
            "hidden",
            "admin/missing.txt",
            "missing",
            "admin/*",
            "admin/missing*",
            "missing/*",
            "*/secret.txt",
            "*",
    })
    public void testOutsideOfBasePathIsRefused(String file) {
        for (HdfsDataFragmenter fragmenter : fragmenters("a.txt")) {
            assertRefused(fragmenter, new Path(root.resolve(file).toString()));
        }
    }

    @Test
    public void testOneFileOutsideOfBasePathFailsTheRequest() {
        JobConf jobConf = new JobConf(configuration);
        PxfInputFormat.setInputPaths(jobConf, new Path(root + "/share/a.txt"), new Path(root + "/admin/secret.txt"));
        PxfInputFormat inputFormat = new PxfInputFormat(new Path(root + "/share"));
        assertRefused(assertThrows(Exception.class, () -> inputFormat.listStatus(jobConf)));
        assertRefused(assertThrows(Exception.class, () -> inputFormat.getSplits(jobConf, 1)));
    }

    @Test
    public void testFragmentersUseTheRestriction() {
        PxfInputFormat otherBasePath = new PxfInputFormat(new Path(root + "/admin"));
        List<HdfsDataFragmenter> fragmenters = Arrays.asList(
                new HdfsDataFragmenter() {
                    @Override
                    protected PxfInputFormat getPxfInputFormat() {
                        return otherBasePath;
                    }
                },
                new HdfsFileFragmenter() {
                    @Override
                    protected PxfInputFormat getPxfInputFormat() {
                        return otherBasePath;
                    }
                });
        for (HdfsDataFragmenter fragmenter : fragmenters) {
            // the option must not hide the error
            initialize(fragmenter, "a.txt", "IGNORE_MISSING_PATH");
            assertRefused(assertThrows(Exception.class, fragmenter::getFragments));
            assertRefused(assertThrows(Exception.class, fragmenter::getFragmentStats));
        }
    }

    @Test
    public void testListedFilesAreCheckedAsWell() {
        BasePath basePath = new BasePath(new Path(root + "/share"));
        basePath.verify(new Path(root + "/share/a.txt"));
        assertRefused(assertThrows(Exception.class, () -> basePath.verify(new Path(root + "/share2/secret.txt"))));
    }

    @Test
    public void testInsideOfBasePathIsReturned() throws Exception {
        assertFiles("a.txt", "share/a.txt");
        assertFiles("/a.txt", "share/a.txt");
        assertFiles("sub", "share/sub/b.txt", "share/sub/c.txt");
        assertFiles("sub/*.txt", "share/sub/b.txt", "share/sub/c.txt");
        assertFiles("sub/{b,c}.txt", "share/sub/b.txt", "share/sub/c.txt");
        assertFiles("{a.txt,sub/b.txt}", "share/a.txt", "share/sub/b.txt");
        assertFiles("s*/{b,c}.t?t", "share/sub/b.txt", "share/sub/c.txt");
        assertFiles("*/[bc].txt", "share/sub/b.txt", "share/sub/c.txt");
        for (String missing : new String[]{"missing.txt", "missing*", "sub/missing/*"}) {
            for (HdfsDataFragmenter fragmenter : fragmenters(missing)) {
                assertThrows(InvalidInputException.class, fragmenter::getFragments);
            }
        }
    }

    @Test
    public void testFormsOfBasePath() throws Exception {
        for (String basePath : new String[]{root + "/share/", root + "//share", root + "/./share", root + "/admin/../share",
                root.toString().substring(1) + "/share"}) {
            configuration.set("pxf.fs.basePath", basePath);
            assertFiles("a.txt", "share/a.txt");
            for (HdfsDataFragmenter fragmenter : fragmenters("a.txt")) {
                assertRefused(fragmenter, new Path(root + "/admin/secret.txt"));
            }
        }
    }

    @Test
    public void testRootBasePathAllowsEverything() throws Exception {
        configuration.set("pxf.fs.basePath", "/");
        assertFiles(root + "/admin/secret.txt", "admin/secret.txt");
    }

    @Test
    public void testSymbolicLinkInBasePathIsFollowed() throws Exception {
        Files.createSymbolicLink(root.resolve("share/link"), root.resolve("admin"));
        assertFiles("link/secret.txt", "share/link/secret.txt");
        assertFiles("link/*", "share/link/secret.txt");
    }

    @Test
    public void testObjectStoreWithBucketInBasePath() throws Exception {
        useRemoteFileSystem("s3a", "file:///");
        configuration.set("pxf.fs.basePath", "bucket" + root + "/share");
        assertRemote("s3a://bucket");
    }

    @Test
    public void testHdfs() throws Exception {
        useRemoteFileSystem("hdfs", "hdfs://namenode:8020");
        assertRemote("hdfs://namenode:8020");
    }

    @Test
    public void testNoBasePathMeansNoRestriction() throws Exception {
        useRemoteFileSystem("hdfs", "hdfs://namenode:8020");
        configuration.unset("pxf.fs.basePath");
        assertFiles(root + "/admin/secret.txt", "admin/secret.txt");
    }

    private void useRemoteFileSystem(String scheme, String defaultFS) {
        profileScheme = scheme;
        configuration.set("fs.defaultFS", defaultFS);
        configuration.setClass("fs." + scheme + ".impl", RemoteFileSystem.class, FileSystem.class);
        configuration.setBoolean("fs." + scheme + ".impl.disable.cache", true);
    }

    private void assertRemote(String prefix) throws Exception {
        assertFiles("sub/*", "share/sub/b.txt", "share/sub/c.txt");
        for (HdfsDataFragmenter fragmenter : fragmenters("a.txt")) {
            assertEquals(prefix + root + "/share/a.txt", fragmenter.getFragments().get(0).getSourceName());
        }
        for (HdfsDataFragmenter fragmenter : fragmenters("a.txt")) {
            assertRefused(fragmenter, new Path(prefix + root + "/admin/secret.txt"));
        }
    }

    /**
     * Serves local files under the URI of a remote filesystem
     */
    public static class RemoteFileSystem extends RawLocalFileSystem {
        private URI uri;

        @Override
        public void initialize(URI uri, Configuration conf) throws IOException {
            this.uri = URI.create(uri.getScheme() + "://" + uri.getAuthority());
            super.initialize(uri, conf);
        }

        @Override
        public URI getUri() {
            // the constructor of the parent class calls this method before initialize()
            return uri == null ? super.getUri() : uri;
        }
    }

    private void assertRefused(HdfsDataFragmenter fragmenter, Path path) {
        assertRefused(assertThrows(Exception.class, () -> fragmenter.getSplits(path), path.toString()));
    }

    private void assertRefused(Exception e) {
        assertEquals(PxfRuntimeException.class, e.getClass(), () -> "unexpected " + e);
        assertEquals(ERROR, e.getMessage());
    }

    private void assertFiles(String dataSource, String... expected) throws Exception {
        List<String> expectedPaths = Arrays.stream(expected).map(f -> root.resolve(f).toString()).collect(Collectors.toList());
        for (HdfsDataFragmenter fragmenter : fragmenters(dataSource)) {
            List<String> paths = fragmenter.getFragments().stream()
                    .map(Fragment::getSourceName)
                    .map(name -> new Path(name).toUri().getPath())
                    .sorted()
                    .collect(Collectors.toList());
            assertEquals(expectedPaths, paths, fragmenter.getClass().getSimpleName() + " " + dataSource);
        }
    }

    private List<HdfsDataFragmenter> fragmenters(String dataSource) {
        List<HdfsDataFragmenter> fragmenters = Arrays.asList(new HdfsDataFragmenter(), new HdfsFileFragmenter());
        fragmenters.forEach(fragmenter -> initialize(fragmenter, dataSource));
        return fragmenters;
    }

    private void initialize(HdfsDataFragmenter fragmenter, String dataSource, String... trueOptions) {
        RequestContext context = new RequestContext();
        context.setConfig("default");
        context.setUser("test-user");
        context.setProfileScheme(profileScheme);
        context.setConfiguration(configuration);
        context.setDataSource(dataSource);
        for (String option : trueOptions) {
            context.addOption(option, "true");
        }
        fragmenter.setRequestContext(context);
        fragmenter.afterPropertiesSet();
    }

    private void write(String file) throws Exception {
        java.nio.file.Path path = root.resolve(file);
        Files.createDirectories(path.getParent());
        Files.write(path, "data\n".getBytes(StandardCharsets.UTF_8));
    }
}
