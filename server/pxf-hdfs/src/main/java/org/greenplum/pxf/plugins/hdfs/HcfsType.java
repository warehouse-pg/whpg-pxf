package org.greenplum.pxf.plugins.hdfs;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.apache.hadoop.conf.Configuration;
import org.apache.hadoop.fs.FileSystem;
import org.apache.hadoop.fs.Path;
import org.apache.hadoop.io.compress.CompressionCodec;
import org.apache.hadoop.mapreduce.MRJobConfig;
import org.greenplum.pxf.api.error.PxfRuntimeException;
import org.greenplum.pxf.api.model.RequestContext;
import org.greenplum.pxf.api.utilities.Utilities;
import org.greenplum.pxf.plugins.hdfs.utilities.BasePath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.util.Arrays;

import static org.apache.hadoop.fs.FileSystem.FS_DEFAULT_NAME_KEY;
import static org.greenplum.pxf.api.model.ConfigurationFactory.PXF_CONFIG_SERVER_DIRECTORY_PROPERTY;
import static org.greenplum.pxf.api.model.ConfigurationFactory.PXF_SERVER_NAME_PROPERTY;

public enum HcfsType {
    // We prefer ABFSS over ABFS for Azure Data Lake Gen 2,
    // as it uses SSL for communication to Azure servers
    ABFSS,
    CUSTOM {
        @Override
        public String getDataUri(RequestContext context) {
            String profileScheme = StringUtils.isBlank(context.getProfileScheme()) ? "" : context.getProfileScheme() + "://";
            return getDataUriForPrefix(context, profileScheme);
        }

        @Override
        protected String getBaseUri(RequestContext context) {
            String profileScheme = StringUtils.isBlank(context.getProfileScheme()) ? "" : context.getProfileScheme() + "://";
            return getDataUriForPrefix(context.getConfiguration(), "", profileScheme);
        }
    },
    FILE {
        @Override
        protected String validateAndNormalizeBasePath(String serverName, String basePath) {
            if (StringUtils.isBlank(basePath))
                throw new PxfRuntimeException(
                        String.format("invalid configuration for server '%s'", serverName),
                        String.format("Configure a valid value for '%s' property for server '%s' to access the filesystem.",
                                CONFIG_KEY_BASE_PATH, serverName));

            return "/".equals(basePath)
                    ? "/"
                    : "/" + Strings.CS.removeEnd(Strings.CS.removeStart(basePath, "/"), "/") + "/";
        }
    },
    GS,
    HDFS,
    S3,
    S3A,
    S3N,
    // We prefer WASBS over WASB for Azure Blob Storage,
    // as it uses SSL for communication to Azure servers
    WASBS;

    public static final String CONFIG_KEY_BASE_PATH = "pxf.fs.basePath";

    protected Logger LOG = LoggerFactory.getLogger(this.getClass());

    private static final String FILE_SCHEME = "file";
    protected String prefix;

    HcfsType() {
        this(null);
    }

    HcfsType(String prefix) {
        this.prefix = (prefix != null ? prefix : name().toLowerCase()) + "://";
    }

    public static HcfsType fromString(String s) {
        return Arrays.stream(HcfsType.values())
                .filter(v -> v.name().equals(s))
                .findFirst()
                .orElse(HcfsType.CUSTOM);
    }

    /**
     * Returns the type of filesystem being accesses
     * Profile will override the default filesystem configured
     *
     * @param context The input data parameters
     * @return an absolute data path
     */
    public static HcfsType getHcfsType(RequestContext context) {
        String scheme = getScheme(context);

        // now we have scheme, resolve to enum
        HcfsType type = HcfsType.fromString(scheme.toUpperCase());
        // disableSecureTokenRenewal for this configuration if non-secure
        type.getDataUriForPrefix(context.getConfiguration(), "/", scheme);
        return type;
    }

    private static String getScheme(RequestContext context) {
        // if defaultFs is defined and not file://, it takes precedence over protocol
        String schemeFromContext = context.getProfileScheme();
        URI defaultFS = FileSystem.getDefaultUri(context.getConfiguration());
        String defaultFSScheme = defaultFS.getScheme();
        if (StringUtils.isBlank(defaultFSScheme)) {
            throw new IllegalStateException(String.format("No scheme for property %s=%s", FS_DEFAULT_NAME_KEY, defaultFS));
        }

        // protocol from RequestContext will take precedence over defaultFS
        if (StringUtils.isNotBlank(schemeFromContext)) {
            checkForConfigurationMismatch(defaultFSScheme, schemeFromContext, context.getServerName(), context.getConfiguration().get(PXF_CONFIG_SERVER_DIRECTORY_PROPERTY));
            return schemeFromContext;
        }

        return defaultFSScheme;
    }

    private static void checkForConfigurationMismatch(String defaultFSScheme, String schemeFromContext, String serverName, String configurationDirectory) {
        // do not allow protocol mismatch, unless defaultFs has file:// scheme
        if (!FILE_SCHEME.equals(defaultFSScheme) &&
                !Strings.CI.equals(defaultFSScheme, schemeFromContext)) {
            throw new PxfRuntimeException(
                    String.format("profile '%s' is not compatible with server's '%s' configuration ('%s')",
                            schemeFromContext, serverName, defaultFSScheme),
                    String.format("Ensure that '%s' includes only the configuration files for profile '%s'.",
                            configurationDirectory, schemeFromContext));
        }
    }

    /**
     * Returns a unique fully resolved URI including the protocol for write.
     * The filename is generated with the transaction and segment IDs resulting
     * in <TRANSACTION-ID>_<SEGMENT-ID>.
     *
     * @param context The input data parameters
     * @return an absolute data path for write
     */
    public String getUriForWrite(RequestContext context) {
        return getUriForWrite(context, null, null);
    }

    /**
     * Returns a unique fully resolved URI including the protocol for write.
     * The filename is generated with the transaction and segment IDs resulting
     * in <TRANSACTION-ID>_<SEGMENT-ID>. If a compressionCodec is provided, the
     * default codec extension will be appended to the name of the file.
     *
     * @param context          the input data parameters
     * @param extension        the extension for the file type to use before the compression extension
     * @param compressionCodec the compression coded used for the extension
     * @return an absolute data path for write
     */
    public String getUriForWrite(RequestContext context, String extension, CompressionCodec compressionCodec) {
        String fileName = String.format("%s/%s_%d",
                Strings.CS.removeEnd(getDataUri(context), "/"),
                context.getTransactionId(),
                context.getSegmentId());

        if (extension != null) {
            // append type extension to the filename
            fileName += extension.startsWith(".") ? extension : "." + extension;
        }

        if (compressionCodec != null) {
            // append codec extension to the filename
            fileName += compressionCodec.getDefaultExtension();
        }

        LOG.debug("File name for write: {}", fileName);
        return fileName;
    }

    /**
     * Returns a fully resolved path include protocol
     *
     * @param context The input data parameters
     * @return an absolute data path
     */
    public String getDataUri(RequestContext context) {
        return getDataUriForPrefix(context, this.prefix);
    }

    /**
     * Returns a fully resolved path include protocol
     *
     * @param path The path to file
     * @return an absolute data path
     */
    public String getDataUri(Configuration configuration, String path) {
        return getDataUriForPrefix(configuration, path, this.prefix);
    }

    /**
     * Returns the URI that the data sources of the server are relative to.
     *
     * @param context The input data parameters
     * @return the URI of the base path, or of the root of the filesystem if there is none
     */
    protected String getBaseUri(RequestContext context) {
        return getDataUriForPrefix(context.getConfiguration(), "", this.prefix);
    }

    /**
     * Returns the file to read for the current fragment. Fails if the file is not
     * on the filesystem of the server or not under its base path. Accessors have to
     * get the file from here.
     *
     * @param context The input data parameters, with the name of the file as the data source
     * @return the path of the file
     */
    public static Path getFileForRead(RequestContext context) {
        return getFileForRead(context, new Path(context.getDataSource()));
    }

    /**
     * Returns the given file if the current fragment may read it. Fails if the file
     * is not on the filesystem of the server or not under its base path. For an
     * accessor that does not open the data source as a path string: it has to pass
     * the file in the form that it opens, and open the file that is returned.
     *
     * @param context The input data parameters
     * @param file    The file that the accessor is about to open
     * @return the given file
     */
    public static Path getFileForRead(RequestContext context, Path file) {
        Configuration configuration = context.getConfiguration();
        // fails for local files if there is no base path
        Path base = new Path(getHcfsType(context).getBaseUri(context));

        URI defaultFS = FileSystem.getDefaultUri(configuration);
        URI uri = file.toUri();
        String scheme = uri.getScheme() == null ? defaultFS.getScheme() : uri.getScheme();
        String authority = uri.getScheme() == null && uri.getAuthority() == null ? defaultFS.getAuthority() : uri.getAuthority();
        // an object store has no authority here if the base path does not start with a bucket
        String baseAuthority = base.toUri().getAuthority();
        if (!isSameFileSystem(base.toUri().getScheme(), scheme, configuration)
                || StringUtils.isNotEmpty(baseAuthority) && !baseAuthority.equalsIgnoreCase(authority)) {
            throw new PxfRuntimeException("the provided path is invalid. It does not refer to the filesystem configured for the server");
        }
        new BasePath(base).verify(file);
        return file;
    }

    private static boolean isSameFileSystem(String scheme, String otherScheme, Configuration configuration) {
        if (scheme.equalsIgnoreCase(otherScheme)) {
            return true;
        }
        try {
            // files can be reported with another scheme of the same filesystem, such as s3a for s3
            return FileSystem.getFileSystemClass(scheme, configuration) == FileSystem.getFileSystemClass(otherScheme, configuration);
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Returns the normalized data source for the given protocol
     *
     * @param dataSource The path to the data source
     * @return the normalized path to the data source
     */
    public String validateAndNormalizeDataSource(String dataSource) {

        String effectiveDataSource = Strings.CS.removeStart(dataSource, "/");

        if ("..".equals(effectiveDataSource)
                || Strings.CS.contains(effectiveDataSource, "../")
                || Strings.CS.endsWith(effectiveDataSource, "/..")) {
            // Disallow relative paths
            throw new IllegalArgumentException(String
                    .format("the provided path '%s' is invalid. Relative paths are not allowed by PXF", effectiveDataSource));
        }

        if (Strings.CS.contains(effectiveDataSource, "$")) {
            // Disallow $ to prevent users to access environment variables
            throw new IllegalArgumentException(String
                    .format("the provided path '%s' is invalid. The dollar sign character ($) is not allowed by PXF", effectiveDataSource));
        }

        return effectiveDataSource;
    }

    protected String getDataUriForPrefix(RequestContext context, String scheme) {
        return getDataUriForPrefix(context.getConfiguration(), context.getDataSource(), scheme);
    }

    protected String getDataUriForPrefix(Configuration configuration, String dataSource, String scheme) {

        URI defaultFS = FileSystem.getDefaultUri(configuration);

        String uri;
        String normalizedBasePath = validateAndNormalizeBasePath(configuration.get(PXF_SERVER_NAME_PROPERTY), configuration.get(CONFIG_KEY_BASE_PATH));
        String normalizedDataSource = validateAndNormalizeDataSource(dataSource);

        if (FILE_SCHEME.equals(defaultFS.getScheme())) {
            // if the defaultFS is file://, but enum is not FILE, use enum scheme only
            uri = Strings.CS.removeEnd(scheme, "://") + "://" + normalizedBasePath + normalizedDataSource;
        } else {
            // if the defaultFS is not file://, use it, instead of enum scheme and append user's path
            uri = Strings.CS.removeEnd(defaultFS.toString(), "/") + "/" + normalizedBasePath + normalizedDataSource;
        }

        disableSecureTokenRenewal(uri, configuration);
        return uri;
    }

    /**
     * Validates the basePath and normalizes it for the appropriate filesystem
     *
     * @param serverName the name of the server being accessed
     * @param basePath   the basePath as configured by the user
     * @return the normalized basePath
     */
    protected String validateAndNormalizeBasePath(String serverName, String basePath) {
        return StringUtils.isBlank(basePath)
                // Return an empty string to prevent "null" in the string concatenation
                ? ""
                : Strings.CS.removeEnd(Strings.CS.removeStart(basePath, "/"), "/") + "/";
    }

    /**
     * For secured cluster, circumvent token renewal for non-HDFS hcfs access (such as s3 etc)
     *
     * @param uri           URI of the resource to access
     * @param configuration configuration used for HCFS operations
     */
    protected void disableSecureTokenRenewal(String uri, Configuration configuration) {
        if (Utilities.isSecurityEnabled(configuration) || StringUtils.isBlank(uri))
            return;

        // find the "host" that TokenCache will check against the exclusion list, for cloud file systems (like S3)
        // it might actually be a bucket in the full resource path
        String host = Utilities.getHost(uri);
        if (host != null) {
            LOG.debug("Disabling token renewal for host {} for path {}", host, uri);
            // disable token renewal for the "host" in the path
            configuration.set(MRJobConfig.JOB_NAMENODES_TOKEN_RENEWAL_EXCLUDE, host);
        }
    }
}
