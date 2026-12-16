package org.jahia.modules.formidable.engine.api;

import javax.servlet.http.HttpServletResponse;
import java.util.List;

/**
 * Thrown by a {@link FormAction} to signal a processing failure.
 * The HTTP status code is forwarded to the client as the response status, with two
 * reservations: only an error status is honoured (a value outside 400-599 falls back
 * to the pipeline's generic action-failure status), and a failure caused by the
 * platform's read-only mode always answers 503 with the maintenance code, whatever
 * status the action chose. The response body carries the opaque error code, never
 * this exception's message.
 *
 * <p>An action that wants the visitor to read why it refused throws a {@link #refusal}: the error code becomes
 * {@code FMDB-018}, the body carries the visitor message above the form, and optionally messages anchored under
 * fields ({@link VisitorFieldMessage}). Every text is the action's own, plain and already translated in the
 * submission's locale (core's {@code org.jahia.utils.i18n.Messages.get} reads the action module's bundle); the
 * engine escapes it. Anyone who can submit the form reads it, so it stays generic: a sign-in says "wrong e-mail or
 * password" above the form and names no field.</p>
 */
public class FormActionException extends Exception {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    /** What the visitor reads above the form; {@code null} when the failure is opaque (FMDB-008). */
    private final String visitorMessage;
    /** What the visitor reads under fields; empty when the refusal names none. */
    private final transient List<VisitorFieldMessage> fieldMessages;

    public FormActionException(String message, int httpStatus) {
        this(message, httpStatus, null, null, List.of());
    }

    public FormActionException(String message, int httpStatus, Throwable cause) {
        this(message, httpStatus, cause, null, List.of());
    }

    private FormActionException(String message, int httpStatus, Throwable cause, String visitorMessage,
                                List<VisitorFieldMessage> fieldMessages) {
        super(message);
        if (cause != null) {
            // Throwable(String, null) would fix the cause to null: a caller could no longer initCause
            initCause(cause);
        }
        this.httpStatus = httpStatus;
        this.visitorMessage = visitorMessage;
        this.fieldMessages = fieldMessages;
    }

    /** HTTP status to return to the client (e.g. 400, 500). */
    public int getHttpStatus() {
        return httpStatus;
    }

    public static FormActionException serverError(String message) {
        return new FormActionException(message, HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
    }

    public static FormActionException serverError(String message, Throwable cause) {
        return new FormActionException(message, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, cause);
    }

    public static FormActionException badRequest(String message) {
        return new FormActionException(message, HttpServletResponse.SC_BAD_REQUEST);
    }

    /**
     * A refusal the visitor reads above the form ({@code FMDB-018}).
     *
     * @param httpStatus      the response status, an error status (400-599): 422 is the usual choice, 429 for a rate limit
     * @param internalMessage what the server log says, never sent to the browser; never a secret
     * @param visitorMessage  the plain text the visitor reads, already translated; never blank
     */
    public static FormActionException refusal(int httpStatus, String internalMessage, String visitorMessage) {
        return refusal(httpStatus, internalMessage, visitorMessage, List.of(), null);
    }

    /** As {@link #refusal(int, String, String)}, keeping the cause for the log. */
    public static FormActionException refusal(int httpStatus, String internalMessage, String visitorMessage,
                                              Throwable cause) {
        return refusal(httpStatus, internalMessage, visitorMessage, List.of(), cause);
    }

    /**
     * A refusal the visitor reads above the form ({@code FMDB-018}) and under the fields it names. An
     * {@link VisitorFieldMessage.Level#ERROR} blocks the next submission until the visitor changes that field: name a
     * field for "this value is wrong", never for "try again later".
     *
     * @param fieldMessages the messages under fields; one for a field the form does not declare, a hidden input or a field
     *                      that conditional logic hides is dropped
     */
    public static FormActionException refusal(int httpStatus, String internalMessage, String visitorMessage,
                                              List<VisitorFieldMessage> fieldMessages) {
        return refusal(httpStatus, internalMessage, visitorMessage, fieldMessages, null);
    }

    /** As {@link #refusal(int, String, String, List)}, keeping the cause for the log. */
    public static FormActionException refusal(int httpStatus, String internalMessage, String visitorMessage,
                                              List<VisitorFieldMessage> fieldMessages, Throwable cause) {
        if (visitorMessage == null || visitorMessage.isBlank()) {
            throw new IllegalArgumentException("A refusal tells the visitor why: the visitor message is required");
        }
        if (httpStatus < 400 || httpStatus > 599) {
            throw new IllegalArgumentException("A refusal answers an error status (400-599), not " + httpStatus);
        }
        return new FormActionException(internalMessage, httpStatus, cause, visitorMessage,
                fieldMessages == null ? List.of() : List.copyOf(fieldMessages));
    }

    /**
     * The text the visitor reads above the form, or {@code null} when the failure is opaque. Not final: a subclass
     * that already declares this method keeps compiling, and its text reaches the visitor.
     */
    public String getVisitorMessage() {
        return visitorMessage;
    }

    /** The messages the visitor reads under fields; empty when the refusal names none. */
    public final List<VisitorFieldMessage> getFieldMessages() {
        return fieldMessages == null ? List.of() : fieldMessages;
    }
}
