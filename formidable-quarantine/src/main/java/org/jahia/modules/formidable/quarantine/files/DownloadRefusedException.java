package org.jahia.modules.formidable.quarantine.files;

/** A download that did not run: no byte left the quarantine. The message is fixed, and names no value. */
public class DownloadRefusedException extends Exception {

    private static final long serialVersionUID = 1L;

    /** Why the download did not run. */
    public enum Reason {
        /** No such site, held submission or item that the user may download, or no permission: one answer. */
        NOT_FOUND("No held file that the user may download"),
        /** The file access of the platform, the site or the form is not {@code download}. */
        NOT_ALLOWED("The file access does not allow a download of this file"),
        /** The submission is not in {@code needsReview}, or the bytes of the file were deleted. */
        NOT_IN_REVIEW("A file is downloaded only while its submission waits for a review"),
        /** A pass of the run, an operation or another download holds the site, or the submission moved meanwhile. */
        CONFLICT("The held submission is in use or changed: retry"),
        /**
         * The SHA-256 of the bytes differs from the one of the intake: the refusal is in the audit, or in an error line
         * when its record cannot be written.
         */
        INTEGRITY_FAILED("The bytes of the file changed since intake: the download is refused");

        private final String message;

        Reason(String message) {
            this.message = message;
        }

        public String message() {
            return message;
        }
    }

    private final Reason reason;

    public DownloadRefusedException(Reason reason) {
        super(reason.message());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
