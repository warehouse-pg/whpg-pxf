package org.greenplum.pxf.plugins.hdfs.utilities;

import org.apache.hadoop.fs.GlobExpander;
import org.apache.hadoop.fs.GlobFilter;
import org.apache.hadoop.fs.Path;
import org.greenplum.pxf.api.error.PxfRuntimeException;
import org.greenplum.pxf.api.utilities.Utilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;

/**
 * The directory that a server restricts its users to, see pxf.fs.basePath.
 * Only the path components of the URIs are compared, since the filesystem can
 * report a different form of the authority, such as one with a port.
 * Symbolic links are not resolved.
 */
public class BasePath {

    private static final Logger LOG = LoggerFactory.getLogger(BasePath.class);

    private final String directory;

    /**
     * @param basePath the directory that all files must be in
     */
    public BasePath(Path basePath) {
        String path = basePath.toUri().getPath();
        // compare whole directory names, "/data/share2" is not under "/data/share"
        directory = path.endsWith("/") ? path : path + "/";
    }

    /**
     * Fails if the file is not under the base path.
     *
     * @param file the file or directory to check
     */
    public void verify(Path file) {
        if (!contains(file)) {
            throw refuse(file);
        }
    }

    /**
     * Fails if the pattern can refer to anything that is not under the base path.
     * The result does not depend on which files exist. The pattern is interpreted
     * the same way as in the Globber class of Hadoop.
     *
     * @param pattern the path that will be passed to the listing of files
     * @throws IOException if the pattern is malformed
     */
    public void verifyPattern(Path pattern) throws IOException {
        if ("/".equals(directory)) {
            return;
        }
        for (String expanded : GlobExpander.expand(pattern.toUri().getPath())) {
            Path current = new Path("/");
            for (String name : new Path(expanded).toUri().getPath().split("/")) {
                if (name.isEmpty()) {
                    continue;
                }
                if (new GlobFilter(name).hasPattern()) {
                    // the current directory will be listed, and the name will be replaced with the names found in it
                    if (!contains(current)) {
                        throw refuse(pattern);
                    }
                    current = new Path(current, "any");
                } else {
                    current = new Path(current, name.replaceAll("\\\\(.)", "$1"));
                }
            }
            if (!contains(current)) {
                throw refuse(pattern);
            }
        }
    }

    private boolean contains(Path file) {
        String path = file.toUri().getPath() + "/";
        return "/".equals(directory) || path.startsWith(directory) && !path.contains("/../");
    }

    private PxfRuntimeException refuse(Path path) {
        // the path goes only to the log, it must not be disclosed to the user
        LOG.warn("Refusing access to '{}' because it is outside of the base path '{}'",
                Utilities.maskNonPrintables(path.toString()), directory);
        return new PxfRuntimeException("the provided path is invalid. It refers to files outside of the base path configured for the server");
    }
}
