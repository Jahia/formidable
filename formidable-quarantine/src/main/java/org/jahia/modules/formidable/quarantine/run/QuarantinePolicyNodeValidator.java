package org.jahia.modules.formidable.quarantine.run;

import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.decorator.validation.DefaultSkipOnImportGroup;
import org.jahia.services.content.decorator.validation.JCRNodeValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.RepositoryException;

/**
 * The save check of a form's quarantine policy: Jahia runs it at every save of a node with the mixin
 * {@code fmdbqmix:quarantinePolicy}, and the Content Editor shows a refusal on the property it names. When the policy
 * names a scan status, both of its texts are required: an action after release drops a blank value, so a blank text
 * would add no status at all. An import and a publication skip the check. Each getter is named after its property,
 * which is how Jahia ties the refusal to it.
 */
public class QuarantinePolicyNodeValidator implements JCRNodeValidator {

    private static final Logger log = LoggerFactory.getLogger(QuarantinePolicyNodeValidator.class);

    private final JCRNodeWrapper node;

    public QuarantinePolicyNodeValidator(JCRNodeWrapper node) {
        this.node = node;
    }

    /** The text of a release of the files when the policy names a scan status; null otherwise, not checked. */
    @ScanStatusText(groups = DefaultSkipOnImportGroup.class)
    public String getScanStatusClean() {
        return textToCheck(JcrFormPolicies.SCAN_STATUS_CLEAN);
    }

    /** The text of a release of the values alone when the policy names a scan status; null otherwise, not checked. */
    @ScanStatusText(groups = DefaultSkipOnImportGroup.class)
    public String getScanStatusFailed() {
        return textToCheck(JcrFormPolicies.SCAN_STATUS_FAILED);
    }

    /**
     * @return the text, the empty string when the property is missing, or null when the policy names no valid scan
     *         status: an invalid name is refused by the constraint of its own property
     */
    private String textToCheck(String property) {
        try {
            if (!node.hasProperty(JcrFormPolicies.SCAN_STATUS_NAME)
                    || !FormPolicy.isValidName(node.getProperty(JcrFormPolicies.SCAN_STATUS_NAME).getString())) {
                return null;
            }
            return node.hasProperty(property) ? node.getProperty(property).getString() : "";
        } catch (RepositoryException e) {
            if (log.isWarnEnabled()) {
                log.warn("The quarantine policy of {} cannot be read: its scan status texts are not checked on save",
                        node.getPath(), e);
            }
            return null;
        }
    }
}
