package org.jahia.modules.formidable.engine.api;

import java.util.Objects;

/**
 * A message of a form action's refusal that the visitor reads under one field of the form
 * ({@link FormActionException#refusal(int, String, String, java.util.List)}). Immutable.
 *
 * <p>The response carries it in {@code messages}, in the shape a field action's refusal has, and the browser anchors it
 * the same way. The pipeline drops a message whose field the visitor does not see: a field the submitted form does
 * not declare, a hidden input, or a field that conditional logic hides. The refusal's own visitor message, above the
 * form, always stays.</p>
 *
 * @param level how the browser shows the message: {@link Level#ERROR} marks the field invalid, and the visitor must change
 *              its value before the form submits again; {@link Level#WARNING} advises and blocks nothing
 * @param field the node name of the field, as the form submits it
 * @param text  the plain text the visitor reads, already translated in the submission's locale; the engine escapes it.
 *              Never a secret, never the submitted value of a sensitive field
 */
public record VisitorFieldMessage(Level level, String field, String text) {

    /** How the browser shows the message. */
    public enum Level {
        /** The value is wrong: the field is marked invalid until the visitor changes it. */
        ERROR,
        /** An advice: shown under the field, blocks nothing. */
        WARNING
    }

    public VisitorFieldMessage {
        Objects.requireNonNull(level, "level");
        if (field == null || field.isBlank()) {
            throw new IllegalArgumentException("A field message names its field");
        }
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("A field message has a text");
        }
    }

    /** The value of this field is wrong: the visitor must change it to submit again. */
    public static VisitorFieldMessage error(String field, String text) {
        return new VisitorFieldMessage(Level.ERROR, field, text);
    }

    /** An advice on this field, which blocks nothing. */
    public static VisitorFieldMessage warning(String field, String text) {
        return new VisitorFieldMessage(Level.WARNING, field, text);
    }
}
