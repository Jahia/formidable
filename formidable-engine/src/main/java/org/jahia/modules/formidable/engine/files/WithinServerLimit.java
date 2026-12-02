package org.jahia.modules.formidable.engine.files;

import javax.validation.Constraint;
import javax.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A file field's limit must be at least one byte or one file, and at most the server's: the save check of
 * {@link FileFieldLimitsNodeValidator}.
 * The message names the server limit, read when the field is saved ({@link WithinServerLimitValidator}).
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = WithinServerLimitValidator.class)
public @interface WithinServerLimit {

    /** Which server limit bounds the value. */
    enum Limit {
        /** {@code uploadMaxFileSizeBytes}, the value being in MB with decimals. */
        FILE_SIZE,
        /** {@code uploadMaxFileCount}, the value being a number of files. */
        FILE_COUNT
    }

    Limit value();

    /** Replaced by the message that names the server limit. */
    String message() default "fmdbmix_fileField.limit.error";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
