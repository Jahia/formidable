package org.jahia.modules.formidable.engine.files;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import javax.validation.ConstraintValidatorContext;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The save check of a file field's limits: above zero, at most the server's, and a message that names the server's. */
class WithinServerLimitValidatorTest {

    private static final long SERVER_BYTES = 10 * FileFieldLimits.BYTES_PER_MB;
    private static final int SERVER_FILES = 10;

    private record Case(String what, WithinServerLimit.Limit limit, Number value, boolean within) {
    }

    @TestFactory
    Stream<DynamicTest> aValueIsAboveZeroAndAtMostTheServerLimit() {
        return Stream.of(
                new Case("a size under the server limit", WithinServerLimit.Limit.FILE_SIZE, 2.5, true),
                new Case("a size equal to the server limit", WithinServerLimit.Limit.FILE_SIZE, 10.0, true),
                new Case("a size just above the server limit", WithinServerLimit.Limit.FILE_SIZE, 10.000001, false),
                new Case("a size well above the server limit", WithinServerLimit.Limit.FILE_SIZE, 50.0, false),
                new Case("a size of zero", WithinServerLimit.Limit.FILE_SIZE, 0.0, false),
                new Case("a negative size", WithinServerLimit.Limit.FILE_SIZE, -1.0, false),
                new Case("a size that is not a number", WithinServerLimit.Limit.FILE_SIZE, Double.NaN, false),
                new Case("a count under the server limit", WithinServerLimit.Limit.FILE_COUNT, 3L, true),
                new Case("a count equal to the server limit", WithinServerLimit.Limit.FILE_COUNT, 10L, true),
                new Case("a count above the server limit", WithinServerLimit.Limit.FILE_COUNT, 11L, false),
                new Case("a count of zero", WithinServerLimit.Limit.FILE_COUNT, 0L, false)
        ).map(each -> dynamicTest(each.what(), () -> assertEquals(each.within(),
                WithinServerLimitValidator.within(each.limit(), each.value(), SERVER_BYTES, SERVER_FILES))));
    }

    @Test
    void theServerSizeIsShownInMbRoundedDownInTheEditorsLanguage() {
        // 1,500,000 bytes is 1.4305 MB: shown as 1.43, a value the save accepts, and with a comma in French
        assertEquals("10", WithinServerLimitValidator.shownLimit(WithinServerLimit.Limit.FILE_SIZE, SERVER_BYTES, 1, Locale.ENGLISH));
        assertEquals("1.43", WithinServerLimitValidator.shownLimit(WithinServerLimit.Limit.FILE_SIZE, 1_500_000, 1, Locale.ENGLISH));
        assertEquals("1,43", WithinServerLimitValidator.shownLimit(WithinServerLimit.Limit.FILE_SIZE, 1_500_000, 1, Locale.FRENCH));
        assertEquals("12", WithinServerLimitValidator.shownLimit(WithinServerLimit.Limit.FILE_COUNT, 1, 12, Locale.ENGLISH));
        assertTrue(WithinServerLimitValidator.within(WithinServerLimit.Limit.FILE_SIZE, 1.43, 1_500_000, 1));
    }

    private static WithinServerLimitValidator validator(WithinServerLimit.Limit limit, UploadLimitsService service) {
        WithinServerLimitValidator validator = new WithinServerLimitValidator(() -> service,
                (key, locale, shown) -> key + "|" + locale + "|" + shown, () -> Locale.FRENCH);
        validator.initialize(annotation(limit));
        return validator;
    }

    private static UploadLimitsService server() {
        UploadLimitsService service = mock(UploadLimitsService.class);
        when(service.serverMaxFileSizeBytes()).thenReturn(SERVER_BYTES);
        when(service.serverMaxFiles()).thenReturn(SERVER_FILES);
        return service;
    }

    @Test
    void aRefusalNamesTheServerLimitInItsMessage() {
        ConstraintValidatorContext context = mock(ConstraintValidatorContext.class);
        ConstraintValidatorContext.ConstraintViolationBuilder builder = mock(ConstraintValidatorContext.ConstraintViolationBuilder.class);
        when(context.buildConstraintViolationWithTemplate(anyString())).thenReturn(builder);

        boolean valid = validator(WithinServerLimit.Limit.FILE_SIZE, server()).isValid(50.0, context);

        assertFalse(valid);
        verify(context).disableDefaultConstraintViolation();
        verify(context).buildConstraintViolationWithTemplate(WithinServerLimitValidator.SIZE_KEY + "|fr|10");
        verify(builder).addConstraintViolation();
    }

    @Test
    void aCountRefusalNamesTheServerCount() {
        ConstraintValidatorContext context = mock(ConstraintValidatorContext.class);
        when(context.buildConstraintViolationWithTemplate(anyString()))
                .thenReturn(mock(ConstraintValidatorContext.ConstraintViolationBuilder.class));

        assertFalse(validator(WithinServerLimit.Limit.FILE_COUNT, server()).isValid(11L, context));
        verify(context).buildConstraintViolationWithTemplate(WithinServerLimitValidator.COUNT_KEY + "|fr|10");
    }

    @Test
    void anEmptyValueOrAMissingServicePasses() {
        ConstraintValidatorContext context = mock(ConstraintValidatorContext.class);

        assertTrue(validator(WithinServerLimit.Limit.FILE_SIZE, server()).isValid(null, context));
        // without the engine's service the parser still lowers the value: the save is not blocked
        assertTrue(validator(WithinServerLimit.Limit.FILE_SIZE, null).isValid(50.0, context));
        verify(context, never()).buildConstraintViolationWithTemplate(anyString());
    }

    @Test
    void theNodeValidatorNamesEachGetterAfterItsProperty() throws Exception {
        // Verifies how Jahia ties a refusal to its field: the getter's bean property is the CND property's name.
        Method size = FileFieldLimitsNodeValidator.class.getMethod("getMaxFileSizeMb");
        Method count = FileFieldLimitsNodeValidator.class.getMethod("getMaxFiles");

        assertEquals(FileFieldLimits.MAX_FILE_SIZE_MB, "m" + size.getName().substring(4));
        assertEquals(FileFieldLimits.MAX_FILES, "m" + count.getName().substring(4));
        assertSame(WithinServerLimit.Limit.FILE_SIZE, size.getAnnotation(WithinServerLimit.class).value());
        assertSame(WithinServerLimit.Limit.FILE_COUNT, count.getAnnotation(WithinServerLimit.class).value());
        assertNotNull(new FileFieldLimitsValidators().getValidators().get("fmdbmix:fileField"));
    }

    private static WithinServerLimit annotation(WithinServerLimit.Limit limit) {
        return new WithinServerLimit() {
            @Override
            public Limit value() {
                return limit;
            }

            @Override
            public String message() {
                return "";
            }

            @Override
            public Class<?>[] groups() {
                return new Class<?>[0];
            }

            @Override
            @SuppressWarnings("unchecked")
            public Class<? extends javax.validation.Payload>[] payload() {
                return new Class[0];
            }

            @Override
            public Class<? extends Annotation> annotationType() {
                return WithinServerLimit.class;
            }
        };
    }
}
