package org.jahia.modules.formidable.quarantine.files;

/** The effective file access of a site and of a form, as {@link FileAccess#effective} computes it. */
public interface FileAccessSource {

    /** A source that opens nothing, for a caller that has none. */
    FileAccessSource NONE = new FileAccessSource() {
        @Override
        public FileAccess ofSite(String siteKey) {
            return FileAccess.NONE;
        }

        @Override
        public FileAccess ofForm(String siteKey, String formId) {
            return FileAccess.NONE;
        }
    };

    /** @return {@code min(platform, site)}; {@link FileAccess#NONE} when the setting of the site cannot be read */
    FileAccess ofSite(String siteKey);

    /**
     * @return {@code min(platform, site, form)}; {@link FileAccess#NONE} when a setting cannot be read, or the form is
     * not a form of the site
     */
    FileAccess ofForm(String siteKey, String formId);
}
