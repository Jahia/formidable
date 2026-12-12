package org.jahia.modules.formidable.quarantine.files;

/** The bytes of a held file that a download may send, with its name. Not a record: a record compares an array by its reference. */
public final class Download {

    private final String fileName;
    private final byte[] bytes;

    Download(String fileName, byte[] bytes) {
        this.fileName = fileName;
        this.bytes = bytes;
    }

    /** @return the sanitized original name of the file, or {@code null} */
    public String fileName() {
        return fileName;
    }

    /** @return the bytes, whose SHA-256 matched the one of the intake */
    public byte[] bytes() {
        return bytes;
    }
}
