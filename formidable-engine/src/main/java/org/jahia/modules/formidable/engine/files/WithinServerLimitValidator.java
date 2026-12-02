package org.jahia.modules.formidable.engine.files;

import org.jahia.osgi.BundleUtils;
import org.jahia.utils.i18n.JahiaLocaleContextHolder;
import org.jahia.utils.i18n.Messages;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.validation.ConstraintValidator;
import javax.validation.ConstraintValidatorContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * Checks a file field's limit against the server limit when the field is saved: above zero, and at most the server's.
 * The refusal names the server limit, in MB or in files, in the editor's language. Without the engine's limits
 * service the value passes: the parser lowers it to the server limit anyway ({@link FileFieldLimits}).
 */
public class WithinServerLimitValidator implements ConstraintValidator<WithinServerLimit, Number> {

    private static final Logger log = LoggerFactory.getLogger(WithinServerLimitValidator.class);
    static final String BUNDLE = "resources.formidable-engine";
    static final String SIZE_KEY = "fmdbmix_fileField.maxFileSizeMb.limitError";
    static final String COUNT_KEY = "fmdbmix_fileField.maxFiles.limitError";

    /** The text of a refusal: the bundle key, the editor's language and the server limit as shown. */
    interface MessageSource {
        String message(String key, Locale locale, String shownLimit);
    }

    private final Supplier<UploadLimitsService> limits;
    private final MessageSource messages;
    private final Supplier<Locale> editorLocale;
    private WithinServerLimit.Limit limit;

    public WithinServerLimitValidator() {
        this(() -> BundleUtils.getOsgiService(UploadLimitsService.class, null), WithinServerLimitValidator::localized,
                JahiaLocaleContextHolder::getLocale);
    }

    /** The tests' seam: Jahia's OSGi registry, resource bundles and locale need a Jahia runtime. */
    WithinServerLimitValidator(Supplier<UploadLimitsService> limits, MessageSource messages, Supplier<Locale> editorLocale) {
        this.limits = limits;
        this.messages = messages;
        this.editorLocale = editorLocale;
    }

    @Override
    public void initialize(WithinServerLimit annotation) {
        this.limit = annotation.value();
    }

    @Override
    public boolean isValid(Number value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        UploadLimitsService service = limits.get();
        if (service == null) {
            log.debug("The upload limits service is not available: a file field's limit is not checked on save");
            return true;
        }
        long serverBytes = service.serverMaxFileSizeBytes();
        int serverFiles = service.serverMaxFiles();
        if (within(limit, value, serverBytes, serverFiles)) {
            return true;
        }
        Locale locale = editorLocale.get();
        String text = messages.message(limit == WithinServerLimit.Limit.FILE_SIZE ? SIZE_KEY : COUNT_KEY, locale,
                shownLimit(limit, serverBytes, serverFiles, locale));
        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate(text).addConstraintViolation();
        return false;
    }

    /** Whether a field's value is above zero and at most the server limit: a size in MB, or a number of files. */
    static boolean within(WithinServerLimit.Limit limit, Number value, long serverBytes, int serverFiles) {
        if (limit == WithinServerLimit.Limit.FILE_SIZE) {
            double megabytes = value.doubleValue();
            return megabytes > 0 && FileFieldLimits.bytesOf(megabytes) <= serverBytes;
        }
        long files = value.longValue();
        return files > 0 && files <= serverFiles;
    }

    /**
     * The server limit as the message shows it: a number of files, or MB with two decimals at most, rounded down so
     * that the value shown is one the save accepts.
     */
    static String shownLimit(WithinServerLimit.Limit limit, long serverBytes, int serverFiles, Locale locale) {
        NumberFormat format = NumberFormat.getNumberInstance(locale == null ? Locale.ENGLISH : locale);
        if (limit == WithinServerLimit.Limit.FILE_COUNT) {
            return format.format(serverFiles);
        }
        format.setMaximumFractionDigits(2);
        format.setRoundingMode(RoundingMode.DOWN);
        return format.format(BigDecimal.valueOf(serverBytes)
                .divide(BigDecimal.valueOf(FileFieldLimits.BYTES_PER_MB), 2, RoundingMode.DOWN));
    }

    private static String localized(String key, Locale locale, String shownLimit) {
        try {
            return Messages.getWithArgs(BUNDLE, key, locale, shownLimit);
        } catch (Exception e) {
            log.debug("No message for {}: the English one is used", key, e);
            return SIZE_KEY.equals(key)
                    ? "Enter a size above 0 and up to " + shownLimit + " MB, the server limit, or leave the field empty."
                    : "Enter a number from 1 to " + shownLimit + ", the server limit of files, or leave the field empty.";
        }
    }
}
