package org.jahia.modules.formidable.engine.servlet;

import org.jahia.modules.formidable.engine.actions.field.FieldActionMessage;

import java.util.List;

/**
 * Thrown by any step in {@link FormSubmissionPipeline} when the submission must be rejected.
 * Carries an {@link ErrorCode} (returned to the client) and an internal message (logged only) — and, for a
 * refusal that tells the visitor why, the text above the form and the messages anchored on fields, which the response
 * carries in {@code userMessage} and {@code messages}.
 */
final class SubmissionException extends Exception {

    final ErrorCode errorCode;
    final int actionsCompleted;
    final int actionsTotal;
    /** 0 = none: the error code's own status applies. */
    private final int httpStatusOverride;
    /** What the visitor is told, anchored on fields; empty but for a rejection that names fields (FMDB-015, -017, -018). */
    private final transient List<FieldActionMessage> messages;
    /** What a form action's refusal tells the visitor above the form (FMDB-018), plain; {@code null} otherwise. */
    private final transient String visitorMessage;

    SubmissionException(ErrorCode errorCode, String internalMessage) {
        this(errorCode, internalMessage, -1, -1, null);
    }

    /** A field action's refusal: FMDB-015 with the messages the browser anchors on the refused field. */
    SubmissionException(ErrorCode errorCode, String internalMessage, List<FieldActionMessage> messages) {
        this(errorCode, internalMessage, -1, -1, null, 0, messages);
    }

    SubmissionException(ErrorCode errorCode, String internalMessage, Throwable cause) {
        this(errorCode, internalMessage, -1, -1, cause);
    }

    SubmissionException(ErrorCode errorCode, String internalMessage, int actionsCompleted, int actionsTotal) {
        this(errorCode, internalMessage, actionsCompleted, actionsTotal, null);
    }

    SubmissionException(
            ErrorCode errorCode,
            String internalMessage,
            int actionsCompleted,
            int actionsTotal,
            Throwable cause
    ) {
        this(errorCode, internalMessage, actionsCompleted, actionsTotal, cause, 0);
    }

    /**
     * @param httpStatusOverride response status to use instead of the error code's own —
     *                           the status a {@link org.jahia.modules.formidable.engine.api.FormActionException}
     *                           chose, which the SPI promises is forwarded to the client
     */
    SubmissionException(
            ErrorCode errorCode,
            String internalMessage,
            int actionsCompleted,
            int actionsTotal,
            Throwable cause,
            int httpStatusOverride
    ) {
        this(errorCode, internalMessage, actionsCompleted, actionsTotal, cause, httpStatusOverride, null);
    }

    /** @param messages the messages anchored on fields, already escaped; {@code null} or empty for none */
    private SubmissionException(
            ErrorCode errorCode,
            String internalMessage,
            int actionsCompleted,
            int actionsTotal,
            Throwable cause,
            int httpStatusOverride,
            List<FieldActionMessage> messages
    ) {
        super(internalMessage, cause);
        this.errorCode = errorCode;
        this.actionsCompleted = actionsCompleted;
        this.actionsTotal = actionsTotal;
        this.httpStatusOverride = httpStatusOverride;
        this.visitorMessage = null;
        this.messages = messages == null ? List.of() : List.copyOf(messages);
    }

    /**
     * A form action's refusal (FMDB-018), the only rejection that tells the visitor why above the form.
     *
     * @param httpStatus     the status the action chose
     * @param visitorMessage the text above the form, plain: the servlet escapes it
     * @param messages       the messages anchored on fields, already escaped; empty for none
     */
    SubmissionException(
            String internalMessage,
            int actionsCompleted,
            int actionsTotal,
            Throwable cause,
            int httpStatus,
            String visitorMessage,
            List<FieldActionMessage> messages
    ) {
        super(internalMessage, cause);
        this.errorCode = ErrorCode.FMDB_018;
        this.actionsCompleted = actionsCompleted;
        this.actionsTotal = actionsTotal;
        this.httpStatusOverride = httpStatus;
        this.visitorMessage = visitorMessage;
        this.messages = List.copyOf(messages);
    }

    int httpStatus() {
        return httpStatusOverride > 0 ? httpStatusOverride : errorCode.httpStatus;
    }

    /** The messages the response carries; empty but for a rejection that names fields (FMDB-015, -017, -018). */
    List<FieldActionMessage> messages() {
        return messages;
    }

    /** The text of a form action's refusal for the visitor (FMDB-018), plain; {@code null} for every other rejection. */
    String visitorMessage() {
        return visitorMessage;
    }

    boolean hasActionProgress() {
        return actionsCompleted >= 0 && actionsTotal > 0;
    }
}
