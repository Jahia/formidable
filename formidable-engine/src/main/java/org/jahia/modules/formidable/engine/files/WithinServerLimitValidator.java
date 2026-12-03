package org.jahia.modules.formidable.engine.files;

import org.jahia.utils.i18n.JahiaLocaleContextHolder;
import org.jahia.utils.i18n.Messages;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.ServiceReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.validation.ConstraintValidator;
import javax.validation.ConstraintValidatorContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Checks a file field's limit against the server limit when the field is saved: at least one byte or one file, and at
 * most the server's. The refusal names the server limit, in MB or in files, in the editor's language. Without the
 * engine's limits service the value passes, with a warning: the parser lowers it to the server limit anyway
 * ({@link FileFieldLimits}).
 */
public class WithinServerLimitValidator implements ConstraintValidator<WithinServerLimit, Number> {

    private static final Logger log = LoggerFactory.getLogger(WithinServerLimitValidator.class);
    static final String BUNDLE = "resources.formidable-engine";
    static final String SIZE_KEY = "fmdbmix_fileField.maxFileSizeMb.limitError";
    static final String COUNT_KEY = "fmdbmix_fileField.maxFiles.limitError";

    /** The server limits at the time of the save: {@code uploadMaxFileSizeBytes} and {@code uploadMaxFileCount}. */
    record ServerLimits(long fileSizeBytes, int files) {
    }

    /** The text of a refusal: the bundle key, the editor's language and the server limit as shown. */
    @FunctionalInterface
    interface MessageSource {
        String message(String key, Locale locale, String shownLimit);
    }

    private final Supplier<ServerLimits> serverLimits;
    private final MessageSource messages;
    private final Supplier<Locale> editorLocale;
    private WithinServerLimit.Limit limit;

    public WithinServerLimitValidator() {
        this(WithinServerLimitValidator::readServerLimits, WithinServerLimitValidator::localized,
                JahiaLocaleContextHolder::getLocale);
    }

    /** The tests' seam: Jahia's OSGi registry, resource bundles and locale need a Jahia runtime. */
    WithinServerLimitValidator(Supplier<ServerLimits> serverLimits, MessageSource messages,
                               Supplier<Locale> editorLocale) {
        this.serverLimits = serverLimits;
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
        ServerLimits server = serverLimits.get();
        if (server == null) {
            log.warn("The upload limits service is not available: a file field's limit is saved unchecked");
            return true;
        }
        if (within(limit, value, server)) {
            return true;
        }
        Locale locale = Objects.requireNonNullElse(editorLocale.get(), Locale.ENGLISH);
        String text = messages.message(messageKey(limit), locale, shownLimit(limit, server, locale));
        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate(text).addConstraintViolation();
        return false;
    }

    /** Whether a field's value is at least one byte or one file, and at most the server limit. */
    static boolean within(WithinServerLimit.Limit limit, Number value, ServerLimits server) {
        return switch (limit) {
            case FILE_SIZE -> {
                long bytes = FileFieldLimits.bytesOf(value.doubleValue());
                yield bytes >= 1 && bytes <= server.fileSizeBytes();
            }
            case FILE_COUNT -> value.longValue() >= 1 && value.longValue() <= server.files();
        };
    }

    static String messageKey(WithinServerLimit.Limit limit) {
        return switch (limit) {
            case FILE_SIZE -> SIZE_KEY;
            case FILE_COUNT -> COUNT_KEY;
        };
    }

    /**
     * The server limit as the message shows it: a number of files, or MB with two decimals at most (six under 0.01 MB), rounded down so
     * that the value shown is one the save accepts.
     */
    static String shownLimit(WithinServerLimit.Limit limit, ServerLimits server, Locale locale) {
        NumberFormat format = NumberFormat.getNumberInstance(locale);
        return switch (limit) {
            case FILE_COUNT -> format.format(server.files());
            case FILE_SIZE -> {
                BigDecimal megabytes = megabytes(server.fileSizeBytes(), 2);
                int decimals = megabytes.signum() == 0 ? 6 : 2;
                format.setMaximumFractionDigits(decimals);
                format.setRoundingMode(RoundingMode.DOWN);
                yield format.format(megabytes(server.fileSizeBytes(), decimals));
            }
        };
    }

    private static BigDecimal megabytes(long bytes, int decimals) {
        return BigDecimal.valueOf(bytes).divide(BigDecimal.valueOf(FileFieldLimits.BYTES_PER_MB), decimals, RoundingMode.DOWN);
    }

    /** The current server limits, from the engine's service, released once read; null without the service. */
    private static ServerLimits readServerLimits() {
        Bundle bundle = FrameworkUtil.getBundle(UploadLimitsService.class);
        BundleContext context = bundle != null ? bundle.getBundleContext() : null;
        ServiceReference<UploadLimitsService> reference = context != null
                ? context.getServiceReference(UploadLimitsService.class) : null;
        UploadLimitsService service = reference != null ? context.getService(reference) : null;
        if (service == null) {
            return null;
        }
        try {
            return new ServerLimits(service.serverMaxFileSizeBytes(), service.serverMaxFiles());
        } finally {
            context.ungetService(reference);
        }
    }

    private static String localized(String key, Locale locale, String shownLimit) {
        try {
            return Messages.getWithArgs(BUNDLE, key, locale, shownLimit);
        } catch (MissingResourceException e) {
            log.warn("No message for {} in {}: the English one is used", key, locale, e);
            return SIZE_KEY.equals(key)
                    ? "Enter a size of at least 0.000001 and up to " + shownLimit
                    + " MB, the server limit, or leave the field empty to use the server limit."
                    : "Enter a number from 1 to " + shownLimit
                    + ", the server limit of files in a form, or leave the field empty to use the server limit.";
        }
    }
}
