package org.jahia.modules.formidable.quarantine.store;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** An item and a reason belong to the record of a download alone, and the one reason is an integrity failure. */
class AuditRecordTest {

    private static final Instant AT = Instant.parse("2026-11-30T12:00:00Z");
    private static final String USER = "quarReviewer";
    private static final String ITEM = "item0";

    @Test
    void aDownloadNamesItsItemAndMayNameAnIntegrityFailure() {
        assertDoesNotThrow(() -> download(ITEM, null));
        assertDoesNotThrow(() -> download(ITEM, DecisionRecord.INTEGRITY_FAILED));
    }

    @Test
    void anotherOperationNamesNoItemAndNoReason() {
        assertThrows(IllegalArgumentException.class, () -> reject(ITEM, null));
        assertThrows(IllegalArgumentException.class, () -> reject(null, DecisionRecord.INTEGRITY_FAILED));
    }

    @Test
    void aDownloadNamesNoOtherReason() {
        assertThrows(IllegalArgumentException.class, () -> download(ITEM, "CHECK_FAILED"));
    }

    private static AuditRecord download(String item, String reason) {
        return new AuditRecord(AuditRecord.DOWNLOAD, USER, HeldStates.NEEDS_REVIEW, HeldStates.NEEDS_REVIEW, AT, item,
                reason);
    }

    private static AuditRecord reject(String item, String reason) {
        return new AuditRecord("reject", USER, HeldStates.NEEDS_REVIEW, HeldStates.REJECTED, AT, item, reason);
    }
}
