package org.jahia.modules.formidable.quarantine.files;

import java.util.Locale;

/**
 * What a reviewer gets of a held file: {@link #NONE}, the metadata and the verdicts alone, or {@link #DOWNLOAD}, a
 * download for a user who holds the file permission next to the manager permission. The order is the order of access:
 * a lower value is
 * more restrictive.
 */
public enum FileAccess {

    /** No byte leaves the quarantine before the release. */
    NONE("none"),
    /** A download of a held file in {@code needsReview}. */
    DOWNLOAD("download");

    private final String value;

    FileAccess(String value) {
        this.value = value;
    }

    /** @return the value as a setting stores it */
    public String value() {
        return value;
    }

    /**
     * The value a setting stores.
     *
     * @param stored the setting, of any case and with blanks around it
     * @return the value, or {@code null} for an empty setting, which inherits
     * @throws IllegalArgumentException for a value that is neither {@code none} nor {@code download}
     */
    public static FileAccess parse(String stored) {
        if (stored == null || stored.isBlank()) {
            return null;
        }
        String trimmed = stored.trim().toLowerCase(Locale.ROOT);
        for (FileAccess access : values()) {
            if (access.value.equals(trimmed)) {
                return access;
            }
        }
        throw new IllegalArgumentException("Not a value of fileAccess");
    }

    /**
     * The effective value, the one place that computes it: the platform value is the ceiling, and a site and a form
     * can only lower it.
     *
     * @param platform the value of the platform; {@code null} reads as {@link #NONE}
     * @param site     the value of the site, or {@code null} to inherit
     * @param form     the value of the form, or {@code null} to inherit
     * @return {@code min(platform, site, form)}
     */
    public static FileAccess effective(FileAccess platform, FileAccess site, FileAccess form) {
        FileAccess effective = platform == null ? NONE : platform;
        if (site != null && site.compareTo(effective) < 0) {
            effective = site;
        }
        if (form != null && form.compareTo(effective) < 0) {
            effective = form;
        }
        return effective;
    }
}
