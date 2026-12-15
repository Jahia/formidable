package org.jahia.modules.formidable.quarantine.digest;

import java.time.Instant;

/**
 * One submission that entered review, as the digest lists it: never a value, a file name or a field of the submission.
 *
 * @param formTitle  the title of the form in the language of the digest, content that an editor wrote
 * @param receivedAt the time of intake, or {@code null} when the record could not be read
 * @param reason     the reason code of the decision, such as {@code CHECK_FAILED}, or {@code null} when none was read
 */
public record DigestEntry(String formTitle, Instant receivedAt, String reason) {
}
