package org.jahia.modules.formidable.engine.files;

import org.jahia.services.content.decorator.validation.DefaultSkipOnImportGroup;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import javax.validation.ConstraintValidatorContext;
import javax.validation.Payload;
import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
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

/** The save check of a file field's limits: at least one byte or one file, at most the server's, and a message that names the server's. */
class WithinServerLimitValidatorTest {

    private static final long SERVER_BYTES = 10 * FileFieldLimits.BYTES_PER_MB;
    private static final int SERVER_FILES = 10;
    static final WithinServerLimitValidator.ServerLimits SERVER =
            new WithinServerLimitValidator.ServerLimits(SERVER_BYTES, SERVER_FILES);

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
                new Case("a size under one byte", WithinServerLimit.Limit.FILE_SIZE, 0.0000001, false),
                new Case("a size of one byte", WithinServerLimit.Limit.FILE_SIZE, 1.0 / FileFieldLimits.BYTES_PER_MB, true),
                new Case("a negative size", WithinServerLimit.Limit.FILE_SIZE, -1.0, false),
                new Case("a size that is not a number", WithinServerLimit.Limit.FILE_SIZE, Double.NaN, false),
                new Case("a count under the server limit", WithinServerLimit.Limit.FILE_COUNT, 3L, true),
                new Case("a count of one, the lowest value", WithinServerLimit.Limit.FILE_COUNT, 1L, true),
                new Case("a count equal to the server limit", WithinServerLimit.Limit.FILE_COUNT, 10L, true),
                new Case("a count above the server limit", WithinServerLimit.Limit.FILE_COUNT, 11L, false),
                new Case("a count of zero", WithinServerLimit.Limit.FILE_COUNT, 0L, false)
        ).map(each -> dynamicTest(each.what(), () -> assertEquals(each.within(),
                WithinServerLimitValidator.within(each.limit(), each.value(), SERVER))));
    }

    @Test
    void theServerSizeIsShownInMbRoundedDownInTheEditorsLanguage() {
        // 1,500,000 bytes is 1.4305 MB: shown as 1.43, a value the save accepts, and with a comma in French
        WithinServerLimitValidator.ServerLimits odd = new WithinServerLimitValidator.ServerLimits(1_500_000, 12);
        assertEquals("10", WithinServerLimitValidator.shownLimit(WithinServerLimit.Limit.FILE_SIZE, SERVER, Locale.ENGLISH));
        assertEquals("1.43", WithinServerLimitValidator.shownLimit(WithinServerLimit.Limit.FILE_SIZE, odd, Locale.ENGLISH));
        assertEquals("1,43", WithinServerLimitValidator.shownLimit(WithinServerLimit.Limit.FILE_SIZE, odd, Locale.FRENCH));
        assertEquals("12", WithinServerLimitValidator.shownLimit(WithinServerLimit.Limit.FILE_COUNT, odd, Locale.ENGLISH));
        assertTrue(WithinServerLimitValidator.within(WithinServerLimit.Limit.FILE_SIZE, 1.43, odd));
    }

    @Test
    void aServerSizeUnderOneHundredthOfAnMbIsShownWithMoreDecimals() {
        // 8,192 bytes is 0.0078125 MB: two decimals would show 0, a value the save refuses
        WithinServerLimitValidator.ServerLimits tiny = new WithinServerLimitValidator.ServerLimits(8192, 1);
        assertEquals("0.007812", WithinServerLimitValidator.shownLimit(WithinServerLimit.Limit.FILE_SIZE, tiny, Locale.ENGLISH));
        assertTrue(WithinServerLimitValidator.within(WithinServerLimit.Limit.FILE_SIZE, 0.007812, tiny));
    }

    static WithinServerLimitValidator validator(WithinServerLimit.Limit limit,
                                                WithinServerLimitValidator.ServerLimits server) {
        WithinServerLimitValidator validator = new WithinServerLimitValidator(() -> server,
                (key, locale, shown) -> key + "|" + locale + "|" + shown, () -> Locale.FRENCH);
        validator.initialize(annotation(limit));
        return validator;
    }

    /** A context that accepts a violation, as Hibernate Validator hands it over. */
    static ConstraintValidatorContext context() {
        ConstraintValidatorContext context = mock(ConstraintValidatorContext.class);
        when(context.buildConstraintViolationWithTemplate(anyString()))
                .thenReturn(mock(ConstraintValidatorContext.ConstraintViolationBuilder.class));
        return context;
    }

    @Test
    void aRefusalNamesTheServerLimitInItsMessage() {
        ConstraintValidatorContext context = mock(ConstraintValidatorContext.class);
        ConstraintValidatorContext.ConstraintViolationBuilder builder = mock(ConstraintValidatorContext.ConstraintViolationBuilder.class);
        when(context.buildConstraintViolationWithTemplate(anyString())).thenReturn(builder);

        boolean valid = validator(WithinServerLimit.Limit.FILE_SIZE, SERVER).isValid(50.0, context);

        assertFalse(valid);
        verify(context).disableDefaultConstraintViolation();
        verify(context).buildConstraintViolationWithTemplate(WithinServerLimitValidator.SIZE_KEY + "|fr|10");
        verify(builder).addConstraintViolation();
    }

    @Test
    void aCountRefusalNamesTheServerCount() {
        ConstraintValidatorContext context = context();

        assertFalse(validator(WithinServerLimit.Limit.FILE_COUNT, SERVER).isValid(11L, context));
        verify(context).buildConstraintViolationWithTemplate(WithinServerLimitValidator.COUNT_KEY + "|fr|10");
    }

    @Test
    void aRefusalWithNoEditorLocaleIsInEnglish() {
        ConstraintValidatorContext context = context();
        WithinServerLimitValidator noLocale = new WithinServerLimitValidator(() -> SERVER,
                (key, locale, shown) -> key + "|" + locale + "|" + shown, () -> null);
        noLocale.initialize(annotation(WithinServerLimit.Limit.FILE_COUNT));

        assertFalse(noLocale.isValid(11L, context));
        verify(context).buildConstraintViolationWithTemplate(WithinServerLimitValidator.COUNT_KEY + "|en|10");
    }

    @Test
    void anEmptyValueOrAMissingServicePasses() {
        ConstraintValidatorContext context = mock(ConstraintValidatorContext.class);

        assertTrue(validator(WithinServerLimit.Limit.FILE_SIZE, SERVER).isValid(null, context));
        // without the engine's service the parser still lowers the value: the save is not blocked
        assertTrue(validator(WithinServerLimit.Limit.FILE_SIZE, null).isValid(50.0, context));
        verify(context, never()).buildConstraintViolationWithTemplate(anyString());
    }

    @Test
    void theNodeValidatorNamesEachGetterAfterItsProperty() throws Exception {
        // Verifies how Jahia ties a refusal to its field: the getter's bean property is the CND property's name, and
        // the check sits in the group that an import skips.
        Method size = FileFieldLimitsNodeValidator.class.getMethod("getMaxFileSizeMb");
        Method count = FileFieldLimitsNodeValidator.class.getMethod("getMaxFiles");

        assertEquals(FileFieldLimits.MAX_FILE_SIZE_MB, "m" + size.getName().substring(4));
        assertEquals(FileFieldLimits.MAX_FILES, "m" + count.getName().substring(4));
        assertSame(WithinServerLimit.Limit.FILE_SIZE, size.getAnnotation(WithinServerLimit.class).value());
        assertSame(WithinServerLimit.Limit.FILE_COUNT, count.getAnnotation(WithinServerLimit.class).value());
        assertArrayEquals(new Class<?>[]{DefaultSkipOnImportGroup.class}, size.getAnnotation(WithinServerLimit.class).groups());
        assertArrayEquals(new Class<?>[]{DefaultSkipOnImportGroup.class}, count.getAnnotation(WithinServerLimit.class).groups());
        assertNotNull(new FileFieldLimitsValidators().getValidators().get("fmdbmix:fileField"));
    }

    /** The annotation as Hibernate Validator hands it to {@code initialize}. */
    static WithinServerLimit annotation(WithinServerLimit.Limit limit) {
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
            @SuppressWarnings({"unchecked", "rawtypes"})
            public Class<? extends Payload>[] payload() {
                return new Class[0];
            }

            @Override
            public Class<? extends Annotation> annotationType() {
                return WithinServerLimit.class;
            }
        };
    }
}
