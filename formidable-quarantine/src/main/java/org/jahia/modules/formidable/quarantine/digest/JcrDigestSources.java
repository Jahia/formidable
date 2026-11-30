package org.jahia.modules.formidable.quarantine.digest;

import org.jahia.modules.formidable.engine.api.FmdbMixin;
import org.jahia.modules.formidable.quarantine.store.JcrQuarantineSites;
import org.jahia.modules.formidable.quarantine.store.QuarantineTree;
import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.content.decorator.JCRSiteNode;
import org.jahia.services.sites.JahiaSitesService;
import org.jahia.utils.LanguageCodeConverters;

import javax.jcr.ItemNotFoundException;
import javax.jcr.RepositoryException;
import javax.jcr.Value;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The {@link DigestSources} of the module, read with a system session: the site settings in the default workspace, as
 * the retention reads them, and the form in live, as the run reads it.
 */
class JcrDigestSources implements DigestSources {

    private static final String TITLE = "jcr:title";
    private static final String DEFAULT_WORKSPACE = "default";
    private static final String LIVE_WORKSPACE = "live";

    /** Runs the callback in a system session of the workspace and the language. A unit test overrides it. */
    <T> T inSystemSession(String workspace, Locale language, JCRCallback<T> callback) throws RepositoryException {
        return JCRTemplate.getInstance().doExecuteWithSystemSessionAsUser(null, workspace, language, callback);
    }

    /** The site of the key, or {@code null}. A unit test overrides it. */
    JCRSiteNode siteByKey(String siteKey, JCRSessionWrapper session) throws RepositoryException {
        return JahiaSitesService.getInstance().getSiteByKey(siteKey, session);
    }

    @Override
    public Optional<DigestSite> site(String siteKey) throws RepositoryException {
        return inSystemSession(DEFAULT_WORKSPACE, null, session -> {
            if (!session.nodeExists(QuarantineTree.sitePath(siteKey))) {
                return Optional.empty();
            }
            JCRSiteNode site = siteByKey(siteKey, session);
            if (site == null) {
                return Optional.empty();
            }
            String language = site.getDefaultLanguage();
            String title = site.getTitle();
            return Optional.of(new DigestSite(title == null || title.isBlank() ? siteKey : title, addresses(site),
                    language == null ? Locale.ENGLISH : LanguageCodeConverters.languageCodeToLocale(language),
                    site.getServerName()));
        });
    }

    static List<String> addresses(JCRNodeWrapper site) throws RepositoryException {
        List<String> addresses = new ArrayList<>();
        if (site.isNodeType(JcrQuarantineSites.SITE_MIXIN) && site.hasProperty(ReviewDigestSender.ADDRESSES)) {
            for (Value value : site.getProperty(ReviewDigestSender.ADDRESSES).getValues()) {
                addresses.add(value.getString());
            }
        }
        return addresses;
    }

    /**
     * The title of the form in the language. A form with no translation in that language is not seen by a session of
     * the language: its node name stands in, read with no language.
     */
    @Override
    public Optional<String> formTitle(String siteKey, String formId, Locale language) throws RepositoryException {
        Optional<String> title = inSystemSession(LIVE_WORKSPACE, language,
                session -> formName(session, siteKey, formId, true));
        if (title.isPresent() || language == null) {
            return title;
        }
        return inSystemSession(LIVE_WORKSPACE, null, session -> formName(session, siteKey, formId, false));
    }

    private static Optional<String> formName(JCRSessionWrapper session, String siteKey, String formId,
            boolean withTitle) throws RepositoryException {
        JCRNodeWrapper form;
        try {
            form = session.getNodeByIdentifier(formId);
        } catch (ItemNotFoundException e) {
            return Optional.empty();
        }
        if (!form.getPath().startsWith(QuarantineTree.sitePath(siteKey) + "/")
                || !form.isNodeType(FmdbMixin.FORM_ROOT)) {
            return Optional.empty();
        }
        // the session of the language reads the title of its translation
        String title = withTitle && form.hasProperty(TITLE) ? form.getProperty(TITLE).getString() : null;
        return Optional.of(title == null || title.isBlank() ? form.getName() : title);
    }
}
