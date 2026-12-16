package org.jahia.modules.formidable.quarantine.store;

import java.time.Instant;
import java.util.Objects;

/**
 * One audit record of a held submission, as {@link CheckStore} writes it under {@code audit/<n>}: who acted, by which
 * operation, the state before and after, and when. A download leaves the state as it is, and names its item. It holds
 * no value and no byte.
 *
 * @param operation the operation: {@code retry}, {@code release}, {@code resume}, {@code reject}, {@link #RUN}
 *                  when the run of the checks moved the state, or {@link #DOWNLOAD}
 * @param userName  the name of the user that asked for the operation, or {@code null} for the run
 * @param fromState the state before the operation
 * @param toState   the state after the operation
 * @param at        when the operation ended; {@code null} only for a stored record that lacks it
 * @param itemName  the item a download read, such as {@code item0}; {@code null} for any other operation
 * @param reason    why a download was refused, {@link DecisionRecord#INTEGRITY_FAILED}; {@code null} otherwise
 */
public record AuditRecord(String operation, String userName, String fromState, String toState, Instant at,
                          String itemName, String reason) {

    /** The operation of a record that the run of the checks writes. */
    public static final String RUN = "run";
    /** The operation of a record that a download writes: it changes no state. */
    public static final String DOWNLOAD = "download";

    public AuditRecord {
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(fromState, "fromState");
        Objects.requireNonNull(toState, "toState");
        if (!DOWNLOAD.equals(operation) && (itemName != null || reason != null)) {
            throw new IllegalArgumentException("Only a download names an item or a reason: " + operation);
        }
        if (reason != null && !DecisionRecord.INTEGRITY_FAILED.equals(reason)) {
            throw new IllegalArgumentException("A download is refused for an integrity failure alone: " + reason);
        }
    }

    /** A record of an operation that names no item and no reason. */
    public AuditRecord(String operation, String userName, String fromState, String toState, Instant at) {
        this(operation, userName, fromState, toState, at, null, null);
    }
}
