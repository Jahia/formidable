package org.jahia.modules.formidable.quarantine.store;

import java.util.Arrays;
import java.util.Objects;

/**
 * One item of a held submission as a download reads it: the facts it checks, and the bytes, read in one session.
 * It compares the bytes by their content, and its text names their length alone, never a byte.
 *
 * @param state    the stored state of the held submission
 * @param fileName the sanitized original name of the file, or {@code null}
 * @param sha256   the SHA-256 of the item at intake
 * @param bytes    the bytes of the item, the array itself, or {@code null} once they were deleted: the caller hashes
 *                 it and writes it out, and changes nothing
 */
public record HeldFile(String state, String fileName, String sha256, byte[] bytes) {

    /** @return false once the bytes were deleted */
    public boolean bytesPresent() {
        return bytes != null;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof HeldFile that && Objects.equals(state, that.state)
                && Objects.equals(fileName, that.fileName) && Objects.equals(sha256, that.sha256)
                && Arrays.equals(bytes, that.bytes);
    }

    @Override
    public int hashCode() {
        return 31 * Objects.hash(state, fileName, sha256) + Arrays.hashCode(bytes);
    }

    @Override
    public String toString() {
        return "HeldFile[state=" + state + ", sha256=" + sha256 + ", bytes="
                + (bytes == null ? "deleted" : bytes.length) + "]";
    }
}
