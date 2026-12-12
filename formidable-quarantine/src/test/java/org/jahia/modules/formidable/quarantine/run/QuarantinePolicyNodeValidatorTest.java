package org.jahia.modules.formidable.quarantine.run;

import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.junit.jupiter.api.Test;

import javax.jcr.RepositoryException;
import javax.validation.ConstraintValidatorContext;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The save check of a policy: a policy that names a scan status needs both of its texts. */
class QuarantinePolicyNodeValidatorTest {

    private static final ScanStatusTextValidator TEXT = new ScanStatusTextValidator(
            locale -> "refused|" + locale, () -> Locale.FRENCH);

    private static JCRNodeWrapper policy(String name, String clean, String failed) throws RepositoryException {
        JCRNodeWrapper node = mock(JCRNodeWrapper.class);
        property(node, JcrFormPolicies.SCAN_STATUS_NAME, name);
        property(node, JcrFormPolicies.SCAN_STATUS_CLEAN, clean);
        property(node, JcrFormPolicies.SCAN_STATUS_FAILED, failed);
        return node;
    }

    private static void property(JCRNodeWrapper node, String name, String value) throws RepositoryException {
        if (value == null) {
            return;
        }
        JCRPropertyWrapper property = mock(JCRPropertyWrapper.class);
        when(property.getString()).thenReturn(value);
        when(node.hasProperty(name)).thenReturn(true);
        when(node.getProperty(name)).thenReturn(property);
    }

    private static ConstraintValidatorContext context() {
        ConstraintValidatorContext context = mock(ConstraintValidatorContext.class);
        when(context.buildConstraintViolationWithTemplate(anyString()))
                .thenReturn(mock(ConstraintValidatorContext.ConstraintViolationBuilder.class));
        return context;
    }

    @Test
    void aNamedScanStatusWithoutItsCleanTextIsRefused() throws RepositoryException {
        // The defect: a name with no clean text released an empty status, which Save to JCR dropped.
        QuarantinePolicyNodeValidator validator = new QuarantinePolicyNodeValidator(
                policy("scanStatus", null, "failed"));

        assertEquals("", validator.getScanStatusClean());
        assertFalse(TEXT.isValid(validator.getScanStatusClean(), context()));
        assertTrue(TEXT.isValid(validator.getScanStatusFailed(), context()));
    }

    @Test
    void aBlankTextIsRefusedAsAMissingOne() throws RepositoryException {
        QuarantinePolicyNodeValidator validator = new QuarantinePolicyNodeValidator(policy("scanStatus", "ok", "  "));

        assertTrue(TEXT.isValid(validator.getScanStatusClean(), context()));
        assertFalse(TEXT.isValid(validator.getScanStatusFailed(), context()));
    }

    @Test
    void aPolicyWithoutAValidNameHasNoTextToCheck() throws RepositoryException {
        assertNull(new QuarantinePolicyNodeValidator(policy(null, null, null)).getScanStatusClean());
        assertNull(new QuarantinePolicyNodeValidator(policy("jcr:primaryType", null, null)).getScanStatusFailed());
    }

    @Test
    void aRefusalIsInTheEditorsLanguage() {
        ConstraintValidatorContext context = context();

        assertFalse(TEXT.isValid("", context));

        verify(context).disableDefaultConstraintViolation();
        verify(context).buildConstraintViolationWithTemplate("refused|fr");
    }

    @Test
    void aTextThatIsNotCheckedPassesSilently() {
        ConstraintValidatorContext context = mock(ConstraintValidatorContext.class);

        assertTrue(TEXT.isValid(null, context));

        verifyNoInteractions(context);
    }
}
