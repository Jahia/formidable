package org.jahia.modules.formidable.quarantine.files;

import org.jahia.modules.formidable.engine.api.FmdbMixin;
import org.jahia.modules.formidable.quarantine.store.JcrQuarantineSites;
import org.jahia.modules.formidable.quarantine.store.QuarantineTree;
import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;

import javax.jcr.ItemNotFoundException;
import javax.jcr.RepositoryException;
import java.util.Optional;

/**
 * Reads the settings of the file access with a system session. The site setting is read in the default workspace,
 * where the site settings are edited, as its retention is: a lower value applies once it is saved. The form setting is
 * read in live, as the run and the operations read the rest of the policy of the form.
 */
final class JcrFileAccessLevels implements FileAccessSettings.Levels {

    private static final String DEFAULT_WORKSPACE = "default";
    private static final String LIVE_WORKSPACE = "live";
    /** The mixin of the quarantine policy of a form, which carries the setting of the form. */
    static final String POLICY_MIXIN = "fmdbqmix:quarantinePolicy";

    /** Runs the callback in a system session of the workspace. A unit test overrides it with a mocked session. */
    <T> T inSystemSession(String workspace, JCRCallback<T> callback) throws RepositoryException {
        return JCRTemplate.getInstance().doExecuteWithSystemSessionAsUser(null, workspace, null, callback);
    }

    @Override
    public String site(String siteKey) throws RepositoryException {
        return inSystemSession(DEFAULT_WORKSPACE, session -> siteSetting(session, siteKey));
    }

    @Override
    public Optional<String> form(String siteKey, String formId) throws RepositoryException {
        return inSystemSession(LIVE_WORKSPACE, session -> formSetting(session, siteKey, formId));
    }

    static String siteSetting(JCRSessionWrapper session, String siteKey) throws RepositoryException {
        String path = QuarantineTree.sitePath(siteKey);
        if (!session.nodeExists(path)) {
            return null;
        }
        JCRNodeWrapper site = session.getNode(path);
        return site.isNodeType(JcrQuarantineSites.SITE_MIXIN) ? string(site) : null;
    }

    /** The setting of the form, or empty when the identifier names no form below the site. */
    static Optional<String> formSetting(JCRSessionWrapper session, String siteKey, String formId)
            throws RepositoryException {
        JCRNodeWrapper form;
        try {
            form = session.getNodeByIdentifier(formId);
        } catch (ItemNotFoundException e) {
            return Optional.empty();
        }
        if (!form.getPath().startsWith(QuarantineTree.sitePath(siteKey) + "/") || !form.isNodeType(FmdbMixin.FORM_ROOT)) {
            return Optional.empty();
        }
        // Optional.of(null) is not allowed: a form that sets none answers an empty string, which inherits
        String stored = form.isNodeType(POLICY_MIXIN) ? string(form) : null;
        return Optional.of(stored == null ? "" : stored);
    }

    private static String string(JCRNodeWrapper node) throws RepositoryException {
        return node.hasProperty(FileAccessSettings.PROPERTY)
                ? node.getProperty(FileAccessSettings.PROPERTY).getString() : null;
    }
}
