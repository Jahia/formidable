package org.jahia.modules.formidable.quarantine.files;

/**
 * The effective file access of a site and of a form, as {@link FileAccess#effective} computes it. A setting that cannot
 * be read is a failure, {@link IllegalStateException}, and never a value: the caller answers an error, and no file is
 * downloaded.
 */
public interface FileAccessSource {

    /** A source that opens nothing, for a caller that has none. */
    FileAccessSource NONE = new FileAccessSource() {
        @Override
        public FileAccess ofSite(String siteKey) {
            return FileAccess.NONE;
        }

        @Override
        public FileAccess ofForm(String siteKey, String formId, FileAccess site) {
            return FileAccess.NONE;
        }
    };

    /**
     * @return {@code min(platform, site)}
     * @throws IllegalStateException when the setting of the site cannot be read
     */
    FileAccess ofSite(String siteKey);

    /**
     * The value of a form, from the value of its site that {@link #ofSite} answered: a caller that reads several forms
     * of one site reads the site once.
     *
     * @param site the value of {@link #ofSite} for {@code siteKey}
     * @return {@code min(platform, site, form)}; {@link FileAccess#NONE} when the form is not a form of the site
     * @throws IllegalStateException when the setting of the form cannot be read
     */
    FileAccess ofForm(String siteKey, String formId, FileAccess site);

    /**
     * @return {@code min(platform, site, form)}; {@link FileAccess#NONE} when the form is not a form of the site
     * @throws IllegalStateException when a setting cannot be read
     */
    default FileAccess ofForm(String siteKey, String formId) {
        return ofForm(siteKey, formId, ofSite(siteKey));
    }
}
