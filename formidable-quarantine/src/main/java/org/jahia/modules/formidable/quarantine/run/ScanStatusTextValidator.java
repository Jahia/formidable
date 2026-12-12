package org.jahia.modules.formidable.quarantine.run;

import org.jahia.utils.i18n.JahiaLocaleContextHolder;
import org.jahia.utils.i18n.Messages;

import javax.validation.ConstraintValidator;
import javax.validation.ConstraintValidatorContext;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Refuses a blank scan status text. A null value is a text that the save does not check, as the policy names no scan
 * status ({@link QuarantinePolicyNodeValidator}).
 */
public class ScanStatusTextValidator implements ConstraintValidator<ScanStatusText, String> {

    static final String BUNDLE = "resources.formidable-quarantine";
    static final String KEY = "fmdbqmix_quarantinePolicy.scanStatusText.error";
    static final String ENGLISH = "Enter a text: the policy names a scan status, and an action after release drops "
            + "an empty value.";

    private final Function<Locale, String> messages;
    private final Supplier<Locale> editorLocale;

    public ScanStatusTextValidator() {
        this(locale -> Messages.get(BUNDLE, KEY, locale, ENGLISH), JahiaLocaleContextHolder::getLocale);
    }

    /** The tests' seam: Jahia's resource bundles and locale need a Jahia runtime. */
    ScanStatusTextValidator(Function<Locale, String> messages, Supplier<Locale> editorLocale) {
        this.messages = messages;
        this.editorLocale = editorLocale;
    }

    @Override
    public boolean isValid(String text, ConstraintValidatorContext context) {
        if (text == null || !text.isBlank()) {
            return true;
        }
        Locale locale = Objects.requireNonNullElse(editorLocale.get(), Locale.ENGLISH);
        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate(messages.apply(locale)).addConstraintViolation();
        return false;
    }
}
