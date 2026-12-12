package org.jahia.modules.formidable.quarantine.run;

import org.jahia.modules.formidable.engine.api.FmdbMixin;
import org.jahia.services.content.JCRNodeIteratorWrapper;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.junit.jupiter.api.Test;

import javax.jcr.ItemNotFoundException;
import javax.jcr.RepositoryException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** How the run reads the quarantine policy of a form, and finds a field named like its scan status. */
class JcrFormPoliciesTest {

    private static final String STATUS = "documentScanStatus";
    private static final String CLEAN = "scanned-ok";
    private static final String FAILED = "scan-failed";

    private static JCRNodeWrapper node(String name, boolean formElement, JCRNodeWrapper... children)
            throws RepositoryException {
        JCRNodeIteratorWrapper iterator = mock(JCRNodeIteratorWrapper.class);
        when(iterator.iterator()).thenReturn(List.of(children).iterator());
        JCRNodeWrapper node = mock(JCRNodeWrapper.class);
        when(node.getName()).thenReturn(name);
        when(node.isNodeType(FmdbMixin.FORM_ELEMENT)).thenReturn(formElement);
        when(node.getNodes()).thenReturn(iterator);
        return node;
    }

    private static void property(JCRNodeWrapper node, String name, String value) throws RepositoryException {
        JCRPropertyWrapper property = mock(JCRPropertyWrapper.class);
        when(property.getString()).thenReturn(value);
        when(property.getBoolean()).thenReturn(Boolean.parseBoolean(value));
        when(node.hasProperty(name)).thenReturn(true);
        when(node.getProperty(name)).thenReturn(property);
    }

    /** A form with the policy mixin, the scan status name and the fields given. */
    private static JCRNodeWrapper form(String onFail, JCRNodeWrapper fields) throws RepositoryException {
        JCRNodeWrapper form = node("contactForm", false);
        when(form.isNodeType(JcrFormPolicies.POLICY_MIXIN)).thenReturn(true);
        property(form, JcrFormPolicies.ON_FAIL, onFail);
        property(form, JcrFormPolicies.SCAN_STATUS_NAME, STATUS);
        property(form, JcrFormPolicies.SCAN_STATUS_CLEAN, CLEAN);
        property(form, JcrFormPolicies.SCAN_STATUS_FAILED, FAILED);
        property(form, JcrFormPolicies.SHOW_VALUES, "true");
        when(form.hasNode(JcrFormPolicies.FIELDS)).thenReturn(true);
        when(form.getNode(JcrFormPolicies.FIELDS)).thenReturn(fields);
        return form;
    }

    @Test
    void aFormWithoutTheMixinHasTheDefaultPolicy() throws RepositoryException {
        assertSame(FormPolicy.DEFAULT, JcrFormPolicies.policyOf(node("contactForm", false)));
        assertFalse(FormPolicy.DEFAULT.releasesValues());
        assertNull(FormPolicy.DEFAULT.scanStatusName());
    }

    @Test
    void theMixinGivesEachSettingOfThePolicy() throws RepositoryException {
        FormPolicy policy = JcrFormPolicies.policyOf(form("releaseValues", node("fields", false,
                node("fullName", true))));

        assertEquals(new FormPolicy(OnFail.RELEASE_VALUES, STATUS, CLEAN, FAILED, true, false), policy);
        assertEquals(CLEAN, policy.scanStatusClean());
        assertEquals(FAILED, policy.scanStatusFailed());
    }

    @Test
    void aPolicyPublishedWithoutItsCleanTextReleasesTheDefault() throws RepositoryException {
        JCRNodeWrapper form = form("releaseValues", node("fields", false));
        when(form.hasProperty(JcrFormPolicies.SCAN_STATUS_CLEAN)).thenReturn(false);
        when(form.getIdentifier()).thenReturn("form-id");

        List<LogRecord> warnings = warningsOf(() -> {
            FormPolicy policy = JcrFormPolicies.policyOf(form);

            assertEquals(FormPolicy.DEFAULT_CLEAN, policy.scanStatusClean());
            assertEquals(FAILED, policy.scanStatusFailed());
        });

        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).getMessage().contains("form-id"));
        assertTrue(warnings.get(0).getMessage().contains(JcrFormPolicies.SCAN_STATUS_CLEAN));
    }

    @Test
    void aPolicyWithBothTextsLogsNoWarning() throws RepositoryException {
        JCRNodeWrapper form = form("releaseValues", node("fields", false));

        assertTrue(warningsOf(() -> JcrFormPolicies.policyOf(form)).isEmpty());
    }

    private interface PolicyRead {
        void run() throws RepositoryException;
    }

    /** The warnings that {@link JcrFormPolicies} logs while the read runs. */
    private static List<LogRecord> warningsOf(PolicyRead read) throws RepositoryException {
        List<LogRecord> warnings = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord logRecord) {
                if (logRecord.getLevel() == Level.WARNING) {
                    warnings.add(logRecord);
                }
            }

            @Override
            public void flush() {
                // the records stay in the list
            }

            @Override
            public void close() {
                // nothing to release
            }
        };
        Logger logger = Logger.getLogger(JcrFormPolicies.class.getName());
        logger.addHandler(handler);
        try {
            read.run();
        } finally {
            logger.removeHandler(handler);
        }
        return warnings;
    }

    @Test
    void anUnknownOnFailRejects() throws RepositoryException {
        FormPolicy policy = JcrFormPolicies.policyOf(form("releaseAll", node("fields", false)));

        assertEquals(OnFail.REJECT, policy.onFail());
    }

    @Test
    void aFieldInAStepNamedLikeTheScanStatusIsFound() throws RepositoryException {
        JCRNodeWrapper fields = node("fields", false, node("step1", false, node("fieldset", false,
                node(STATUS, true))));

        assertTrue(JcrFormPolicies.policyOf(form("releaseValues", fields)).scanStatusTaken());
    }

    @Test
    void aFieldsetNamedLikeTheScanStatusIsNotAField() throws RepositoryException {
        // fmdb:fieldset carries fmdbmix:formElement and fmdbmix:nonSubmittable: it posts no value
        JCRNodeWrapper fieldset = node(STATUS, true, node("fullName", true));
        when(fieldset.isNodeType(FmdbMixin.NON_SUBMITTABLE)).thenReturn(true);
        JCRNodeWrapper fields = node("fields", false, fieldset);

        assertFalse(JcrFormPolicies.policyOf(form("releaseValues", fields)).scanStatusTaken());
    }

    @Test
    void aFieldInsideAFieldsetNamedLikeTheScanStatusIsFound() throws RepositoryException {
        JCRNodeWrapper fieldset = node("fieldset", true, node(STATUS, true));
        when(fieldset.isNodeType(FmdbMixin.NON_SUBMITTABLE)).thenReturn(true);

        assertTrue(JcrFormPolicies.policyOf(form("releaseValues", node("fields", false, fieldset))).scanStatusTaken());
    }

    @Test
    void aScanStatusNameThatIsNotValidCountsAsNone() throws RepositoryException {
        JCRNodeWrapper form = form("releaseValues", node("fields", false, node("jcr:primaryType", true)));
        property(form, JcrFormPolicies.SCAN_STATUS_NAME, "jcr:primaryType");

        FormPolicy policy = JcrFormPolicies.policyOf(form);

        assertNull(policy.scanStatusName());
        assertFalse(policy.scanStatusTaken());
        assertEquals(OnFail.RELEASE_VALUES, policy.onFail());
    }

    @Test
    void aFormGoneFromLiveHasTheDefaultPolicy() throws RepositoryException {
        JCRSessionWrapper session = mock(JCRSessionWrapper.class);
        when(session.getNodeByIdentifier("gone")).thenThrow(new ItemNotFoundException("gone"));

        assertSame(FormPolicy.DEFAULT, JcrFormPolicies.policyOf(session, "gone"));
    }
}
