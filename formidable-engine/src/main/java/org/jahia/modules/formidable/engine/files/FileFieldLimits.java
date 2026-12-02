package org.jahia.modules.formidable.engine.files;

import org.jahia.services.content.JCRNodeWrapper;

import javax.jcr.RepositoryException;

/**
 * The upload limits an editor sets on a file field, and the one place that turns them into the field's effective
 * limits: the lower of the field's value and the server's, an empty value meaning the server's. A field value can only
 * lower a server limit. The save refuses a value above it ({@link FileFieldLimitsNodeValidator}), and a value saved
 * before an administrator lowered the server limit is lowered here, at every read.
 * <p>
 * The parser enforces the effective limits, the field's view hands them to the browser
 * ({@link UploadLimitsService}), and the docs describe them: all three read these two methods.
 *
 * @param maxFileSizeMb the field's maximum size of one file, in MB of 1,048,576 bytes; null when empty
 * @param maxFiles      the field's maximum number of files; null when empty
 * @param multiple      whether the field takes several files; a field that takes one takes one at most
 */
public record FileFieldLimits(Double maxFileSizeMb, Long maxFiles, boolean multiple) {

    /** The property of the maximum size of one file, in MB with decimals. */
    public static final String MAX_FILE_SIZE_MB = "maxFileSizeMb";
    /** The property of the maximum number of files, read when {@link #MULTIPLE} is on. */
    public static final String MAX_FILES = "maxFiles";
    /** The property that lets the field take several files. */
    public static final String MULTIPLE = "multiple";
    /** One MB, as the server limits count it: {@code uploadMaxFileSizeBytes=10485760} is 10 MB. */
    public static final long BYTES_PER_MB = 1_048_576L;

    /** A field with no limit of its own: the server limits apply. */
    public static final FileFieldLimits NONE = new FileFieldLimits(null, null, true);

    /**
     * The field's effective size limit of one file, in bytes: its own value when set and lower, else the server's. A
     * value of zero or less, which the save refuses, reads as empty.
     */
    public long maxFileSizeBytes(long serverMaxBytes) {
        if (maxFileSizeMb == null || maxFileSizeMb.isNaN() || maxFileSizeMb <= 0) {
            return serverMaxBytes;
        }
        return Math.min(bytesOf(maxFileSizeMb), serverMaxBytes);
    }

    /**
     * The field's effective number of files: one for a field that takes one file, else its own value when set and
     * lower, else the server's. A value of zero or less, which the save refuses, reads as empty.
     */
    public int maxFiles(int serverMaxFiles) {
        if (!multiple) {
            return Math.min(1, serverMaxFiles);
        }
        if (maxFiles == null || maxFiles <= 0) {
            return serverMaxFiles;
        }
        return (int) Math.min(maxFiles, serverMaxFiles);
    }

    /** A size in MB with decimals, in whole bytes, rounded down: a limit never lets one byte more through. */
    public static long bytesOf(double megabytes) {
        double bytes = Math.floor(megabytes * BYTES_PER_MB);
        return bytes >= Long.MAX_VALUE ? Long.MAX_VALUE : (long) bytes;
    }

    /**
     * The limits a field's node holds. A field without the {@code multiple} property takes one file when its type
     * declares the property, whose default is off, and several when its type has no such setting.
     */
    public static FileFieldLimits of(JCRNodeWrapper field) throws RepositoryException {
        return of(field, field.hasProperty(MULTIPLE) || field.getApplicablePropertyDefinition(MULTIPLE) != null);
    }

    /** {@link #of(JCRNodeWrapper)}, told whether the field's type declares {@code multiple}: the tests' seam. */
    static FileFieldLimits of(JCRNodeWrapper field, boolean declaresMultiple) throws RepositoryException {
        Double size = field.hasProperty(MAX_FILE_SIZE_MB) ? field.getProperty(MAX_FILE_SIZE_MB).getDouble() : null;
        Long count = field.hasProperty(MAX_FILES) ? field.getProperty(MAX_FILES).getLong() : null;
        boolean multiple = field.hasProperty(MULTIPLE) ? field.getProperty(MULTIPLE).getBoolean() : !declaresMultiple;
        return new FileFieldLimits(size, count, multiple);
    }
}
