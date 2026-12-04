package org.jahia.modules.formidable.quarantine.digest;

import org.jahia.modules.formidable.engine.api.FmdbMixin;
import org.jahia.modules.formidable.quarantine.ops.Managers;
import org.jahia.modules.formidable.quarantine.store.QuarantineTree;
import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.jahia.services.content.decorator.JCRGroupNode;
import org.jahia.services.content.decorator.JCRSiteNode;
import org.jahia.services.content.decorator.JCRUserNode;
import org.jahia.services.preferences.user.UserPreferencesHelper;
import org.jahia.services.sites.JahiaSitesService;
import org.jahia.services.usermanager.JahiaGroupManagerService;
import org.jahia.services.usermanager.JahiaUserManagerService;
import org.jahia.utils.LanguageCodeConverters;

import javax.jcr.ItemNotFoundException;
import javax.jcr.RepositoryException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The {@link DigestSources} of the module, read with a system session: the site settings in the default workspace, as
 * the retention reads them, and the managers and the form in live, as the operations and the run read them.
 */
class JcrDigestSources implements DigestSources {

    private static final String TITLE = "jcr:title";
    private static final String DEFAULT_WORKSPACE = "default";
    private static final String LIVE_WORKSPACE = "live";
    private static final String USER = "u:";
    private static final String GROUP = "g:";
    private static final String GRANT = "GRANT";
    /** The groups whose members Jahia implies rather than lists: a grant to one of them names no one to mail. */
    private static final Set<String> IMPLICIT_GROUPS = Set.of(JahiaGroupManagerService.GUEST_GROUPNAME,
            JahiaGroupManagerService.USERS_GROUPNAME, JahiaGroupManagerService.SITE_USERS_GROUPNAME);

    /** Runs the callback in a system session of the workspace and the language. A unit test overrides it. */
    <T> T inSystemSession(String workspace, Locale language, JCRCallback<T> callback) throws RepositoryException {
        return JCRTemplate.getInstance().doExecuteWithSystemSessionAsUser(null, workspace, language, callback);
    }

    /** The site of the key, or {@code null}. A unit test overrides it. */
    JCRSiteNode siteByKey(String siteKey, JCRSessionWrapper session) throws RepositoryException {
        return JahiaSitesService.getInstance().getSiteByKey(siteKey, session);
    }

    /**
     * The address of the user of the name, of the site or of the server, when the digest may mail it. A unit test
     * overrides it.
     */
    Optional<String> userAddress(String name, String siteKey) {
        return Optional.ofNullable(address(JahiaUserManagerService.getInstance().lookupUser(name, siteKey)));
    }

    /**
     * The addresses of the members of the group of the name, of the site or of the server, at any depth, that the
     * digest may mail. A unit test overrides it.
     */
    List<String> memberAddresses(String siteKey, String name) {
        JCRGroupNode group = JahiaGroupManagerService.getInstance().lookupGroup(siteKey, name);
        List<String> addresses = new ArrayList<>();
        if (group != null) {
            for (JCRUserNode member : group.getRecursiveUserMembers()) {
                String address = address(member);
                if (address != null) {
                    addresses.add(address);
                }
            }
        }
        return addresses;
    }

    /** The address of the user, or {@code null} for no user, a locked account or notifications turned off. */
    private static String address(JCRUserNode user) {
        if (user == null || user.isAccountLocked() || UserPreferencesHelper.areEmailNotificationsDisabled(user)) {
            return null;
        }
        return UserPreferencesHelper.getEmailAddress(user);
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
            return Optional.of(new DigestSite(title == null || title.isBlank() ? siteKey : title,
                    language == null ? Locale.ENGLISH : LanguageCodeConverters.languageCodeToLocale(language),
                    site.getServerName()));
        });
    }

    @Override
    public List<String> managerAddresses(String siteKey) throws RepositoryException {
        return inSystemSession(LIVE_WORKSPACE, null, session -> {
            JCRSiteNode site = siteByKey(siteKey, session);
            if (site == null) {
                return List.of();
            }
            // the sender reads each address once: a user in two groups of managers is mailed once
            List<String> addresses = new ArrayList<>();
            for (String principal : holders(site.getAclEntries())) {
                if (principal.startsWith(USER)) {
                    userAddress(principal.substring(USER.length()), siteKey).ifPresent(addresses::add);
                } else if (principal.startsWith(GROUP)
                        && !IMPLICIT_GROUPS.contains(principal.substring(GROUP.length()))) {
                    addresses.addAll(memberAddresses(siteKey, principal.substring(GROUP.length())));
                }
            }
            return addresses;
        });
    }

    /**
     * The principals that hold the role of a manager on the node: for each principal, its nearest entry for the role,
     * the own entries of the node before those it inherits, is a grant. A denial on the site cancels an inherited grant.
     */
    static Set<String> holders(Map<String, List<String[]>> acl) {
        Set<String> holders = new LinkedHashSet<>();
        if (acl == null) {
            return holders;
        }
        for (Map.Entry<String, List<String[]>> principal : acl.entrySet()) {
            for (String[] entry : principal.getValue()) {
                // each entry is the path, the type and the role
                if (entry.length == 3 && Managers.ROLE.equals(entry[2])) {
                    if (GRANT.equals(entry[1])) {
                        holders.add(principal.getKey());
                    }
                    break;
                }
            }
        }
        return holders;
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
