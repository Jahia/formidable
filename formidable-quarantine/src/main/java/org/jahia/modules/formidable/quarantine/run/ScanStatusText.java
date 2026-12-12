package org.jahia.modules.formidable.quarantine.run;

import javax.validation.Constraint;
import javax.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A scan status text must not be blank when the policy names a scan status: the save check of
 * {@link QuarantinePolicyNodeValidator}. The message is read in the editor's language ({@link ScanStatusTextValidator}).
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = ScanStatusTextValidator.class)
public @interface ScanStatusText {

    /** Replaced by the message in the editor's language. */
    String message() default ScanStatusTextValidator.KEY;

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
