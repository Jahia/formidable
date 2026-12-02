package org.jahia.modules.formidable.engine.files;

import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.junit.jupiter.api.Test;

import javax.validation.ConstraintValidatorContext;
import java.lang.annotation.Annotation;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The save check reads a limit only when the save sets or changes it: an old value that a lowered server limit has
 * passed saves untouched with the other settings, and a new or changed value above the limit is refused.
 */
class FileFieldLimitsNodeValidatorTest {

    private static final long SERVER_BYTES = 10 * FileFieldLimits.BYTES_PER_MB;

    private static JCRNodeWrapper field(double sizeMb, long files, boolean isNew, boolean modified) throws Exception {
        JCRNodeWrapper node = mock(JCRNodeWrapper.class);
        JCRPropertyWrapper size = mock(JCRPropertyWrapper.class);
        JCRPropertyWrapper count = mock(JCRPropertyWrapper.class);
        when(size.getDouble()).thenReturn(sizeMb);
        when(size.isNew()).thenReturn(isNew);
        when(size.isModified()).thenReturn(modified);
        when(count.getLong()).thenReturn(files);
        when(count.isNew()).thenReturn(isNew);
        when(count.isModified()).thenReturn(modified);
        when(node.hasProperty(FileFieldLimits.MAX_FILE_SIZE_MB)).thenReturn(true);
        when(node.hasProperty(FileFieldLimits.MAX_FILES)).thenReturn(true);
        when(node.getProperty(FileFieldLimits.MAX_FILE_SIZE_MB)).thenReturn(size);
        when(node.getProperty(FileFieldLimits.MAX_FILES)).thenReturn(count);
        return node;
    }

    private static boolean sizePasses(Double value) {
        UploadLimitsService service = mock(UploadLimitsService.class);
        when(service.serverMaxFileSizeBytes()).thenReturn(SERVER_BYTES);
        when(service.serverMaxFiles()).thenReturn(10);
        WithinServerLimitValidator validator = new WithinServerLimitValidator(() -> service,
                (key, locale, shown) -> key, () -> Locale.ENGLISH);
        validator.initialize(sizeLimit());
        ConstraintValidatorContext context = mock(ConstraintValidatorContext.class);
        when(context.buildConstraintViolationWithTemplate(anyString()))
                .thenReturn(mock(ConstraintValidatorContext.ConstraintViolationBuilder.class));
        return validator.isValid(value, context);
    }

    @Test
    void anUnchangedOldValueAboveALoweredServerLimitSaves() throws Exception {
        // Verifies the developer's decision: the editor saves another setting of a field whose 50 MB was saved before
        // the server limit dropped to 10 MB; the save goes through, and the parser lowers the value at runtime.
        FileFieldLimitsNodeValidator validator = new FileFieldLimitsNodeValidator(field(50.0, 50, false, false));

        assertNull(validator.getMaxFileSizeMb());
        assertNull(validator.getMaxFiles());
        assertTrue(sizePasses(validator.getMaxFileSizeMb()));
    }

    @Test
    void aChangedValueAboveTheServerLimitIsRefused() throws Exception {
        FileFieldLimitsNodeValidator validator = new FileFieldLimitsNodeValidator(field(50.0, 50, false, true));

        assertEquals(50.0, validator.getMaxFileSizeMb());
        assertEquals(50L, validator.getMaxFiles());
        assertFalse(sizePasses(validator.getMaxFileSizeMb()));
    }

    @Test
    void aNewValueAboveTheServerLimitIsRefused() throws Exception {
        FileFieldLimitsNodeValidator validator = new FileFieldLimitsNodeValidator(field(50.0, 50, true, false));

        assertFalse(sizePasses(validator.getMaxFileSizeMb()));
    }

    @Test
    void aFieldWithoutLimitsHasNothingToCheck() {
        FileFieldLimitsNodeValidator validator = new FileFieldLimitsNodeValidator(mock(JCRNodeWrapper.class));

        assertNull(validator.getMaxFileSizeMb());
        assertNull(validator.getMaxFiles());
    }

    private static WithinServerLimit sizeLimit() {
        return new WithinServerLimit() {
            @Override
            public Limit value() {
                return Limit.FILE_SIZE;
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
