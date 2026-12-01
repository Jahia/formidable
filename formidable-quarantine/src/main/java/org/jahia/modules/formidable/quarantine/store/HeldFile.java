package org.jahia.modules.formidable.quarantine.store;

/**
 * One item of a held submission as a download reads it: the facts it checks, and the bytes, read in one session.
 * Not a record: a record compares an array by its reference.
 */
public final class HeldFile {

    private final String state;
    private final String fileName;
    private final String sha256;
    private final byte[] bytes;

    /**
     * @param state    the stored state of the held submission
     * @param fileName the sanitized original name of the file, or {@code null}
     * @param sha256   the SHA-256 of the item at intake
     * @param bytes    the bytes of the item, or {@code null} once they were deleted
     */
    public HeldFile(String state, String fileName, String sha256, byte[] bytes) {
        this.state = state;
        this.fileName = fileName;
        this.sha256 = sha256;
        this.bytes = bytes;
    }

    public String state() {
        return state;
    }

    public String fileName() {
        return fileName;
    }

    public String sha256() {
        return sha256;
    }

    /** @return the bytes, the array itself: the caller hashes it and writes it out, and changes nothing */
    public byte[] bytes() {
        return bytes;
    }

    /** @return false once the bytes were deleted */
    public boolean bytesPresent() {
        return bytes != null;
    }
}
