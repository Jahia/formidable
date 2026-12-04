package org.jahia.modules.formidable.quarantine.digest;

import org.jahia.modules.formidable.engine.api.FmdbMixin;
import org.jahia.modules.formidable.quarantine.ops.Managers;
import org.jahia.modules.formidable.quarantine.store.QuarantineTree;
import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.decorator.JCRSiteNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.jcr.ItemNotFoundException;
import javax.jcr.RepositoryException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The site, the addresses of its managers, and the title of a form, as the digest reads them. */
class JcrDigestSourcesTest {

    private static final String SITE = "digitall";
    private static final String SITE_PATH = "/sites/" + SITE;
    private static final String GRANT = "GRANT";
    private static final String FORM = "6a1f0c3e-0000-4000-8000-000000000001";
    private static final String TITLE = "jcr:title";
    private static final String FORM_PATH = "/sites/" + SITE + "/home/contact";

    /** The session of the language, and the session with no language, which a form with no translation needs. */
    private JCRSessionWrapper session;
    private JCRSessionWrapper sessionWithNoLanguage;
    private JCRSiteNode siteNode;
    private final List<String> opened = new ArrayList<>();
    /** The address of each user that the digest may mail: a locked or silent user has none. */
    private final Map<String, String> users = new HashMap<>();
    /** The addresses of the members of each group that the digest may mail. */
    private final Map<String, List<String>> groups = new HashMap<>();
    private JcrDigestSources sources;

    @BeforeEach
    void setUp() {
        session = mock(JCRSessionWrapper.class);
        sessionWithNoLanguage = mock(JCRSessionWrapper.class);
        sources = new JcrDigestSources() {
            @Override
            <T> T inSystemSession(String workspace, Locale language, JCRCallback<T> callback)
                    throws RepositoryException {
                opened.add(workspace + " " + language);
                return callback.doInJCR(language == null ? sessionWithNoLanguage : session);
            }

            @Override
            JCRSiteNode siteByKey(String siteKey, JCRSessionWrapper read) {
                return SITE.equals(siteKey) ? siteNode : null;
            }

            @Override
            Optional<String> userAddress(String name, String siteKey) {
                assertEquals(SITE, siteKey);
                return Optional.ofNullable(users.get(name));
            }

            @Override
            List<String> memberAddresses(String siteKey, String name) {
                assertEquals(SITE, siteKey);
                return groups.getOrDefault(name, List.of());
            }
        };
    }

    /** The entries of a principal, nearest first: a typed list, as one array would spread into its strings. */
    private static List<String[]> entries(String[]... entries) {
        return List.of(entries);
    }

    /** One entry of the access control of a node: its path, its type and its role. */
    private static String[] entry(String path, String type, String role) {
        return new String[] {path, type, role};
    }

    /** The live site, whose access control holds the entries of each principal, nearest first. */
    private void aLiveSite(Map<String, List<String[]>> acl) {
        siteNode = mock(JCRSiteNode.class);
        when(siteNode.getAclEntries()).thenReturn(acl);
    }

    private JCRNodeWrapper form(JCRSessionWrapper in, String path, boolean isForm, String title)
            throws RepositoryException {
        JCRNodeWrapper form = mock(JCRNodeWrapper.class);
        when(form.getPath()).thenReturn(path);
        when(form.getName()).thenReturn("contact");
        when(form.isNodeType(FmdbMixin.FORM_ROOT)).thenReturn(isForm);
        when(form.hasProperty(TITLE)).thenReturn(title != null);
        if (title != null) {
            JCRPropertyWrapper property = mock(JCRPropertyWrapper.class);
            when(property.getString()).thenReturn(title);
            when(form.getProperty(TITLE)).thenReturn(property);
        }
        when(in.getNodeByIdentifier(FORM)).thenReturn(form);
        return form;
    }

    private void aSite(String title, String language) throws RepositoryException {
        when(sessionWithNoLanguage.nodeExists(QuarantineTree.sitePath(SITE))).thenReturn(true);
        siteNode = mock(JCRSiteNode.class);
        when(siteNode.getTitle()).thenReturn(title);
        when(siteNode.getDefaultLanguage()).thenReturn(language);
        when(siteNode.getServerName()).thenReturn("www.digitall.example");
    }

    @Test
    void theManagersAreTheUsersAndTheMembersOfTheGroupsThatHoldTheRoleOnTheLiveSite() throws Exception {
        users.put("ada", "ada@example.com");
        groups.put("reviewers", List.of("grace@example.com", "hedy@example.com"));
        users.put("editor", "editor@example.com");
        Map<String, List<String[]>> acl = new LinkedHashMap<>();
        acl.put("u:ada", entries(entry(SITE_PATH, GRANT, Managers.ROLE)));
        acl.put("g:reviewers", entries(entry(SITE_PATH, GRANT, Managers.ROLE)));
        // another role of the site names no manager
        acl.put("u:editor", entries(entry(SITE_PATH, GRANT, "editor")));
        aLiveSite(acl);

        assertEquals(List.of("ada@example.com", "grace@example.com", "hedy@example.com"),
                sources.managerAddresses(SITE));
        assertEquals(List.of("live null"), opened);
    }

    @Test
    void theNearestEntryForTheRoleDecidesSoADenialOnTheSiteCancelsAnInheritedGrant() {
        Map<String, List<String[]>> acl = new LinkedHashMap<>();
        acl.put("u:denied", entries(entry(SITE_PATH, "DENY", Managers.ROLE), entry("/sites", GRANT, Managers.ROLE)));
        acl.put("u:inherited", entries(entry(SITE_PATH, GRANT, "editor"), entry("/sites", GRANT, Managers.ROLE)));
        acl.put("u:external", entries(entry(SITE_PATH, "EXTERNAL", Managers.ROLE + "/x")));

        assertEquals(Set.of("u:inherited"), JcrDigestSources.holders(acl));
        assertEquals(Set.of(), JcrDigestSources.holders(null));
    }

    @Test
    void aUserThatTheDigestMayNotMailAndAPrincipalThatIsGoneAddNoAddress() throws Exception {
        users.put("kept", "kept@example.com");
        Map<String, List<String[]>> acl = new LinkedHashMap<>();
        for (String principal : List.of("u:locked", "u:kept", "g:gone", "x:other")) {
            acl.put(principal, entries(entry(SITE_PATH, GRANT, Managers.ROLE)));
        }
        aLiveSite(acl);

        assertEquals(List.of("kept@example.com"), sources.managerAddresses(SITE));
    }

    @Test
    void aGroupOfImplicitMembersNamesNoOne() throws Exception {
        users.put("ada", "ada@example.com");
        for (String implicit : List.of("guest", "users", "site-users")) {
            groups.put(implicit, List.of("someone@example.com"));
        }
        Map<String, List<String[]>> acl = new LinkedHashMap<>();
        for (String principal : List.of("u:ada", "g:guest", "g:users", "g:site-users")) {
            acl.put(principal, entries(entry(SITE_PATH, GRANT, Managers.ROLE)));
        }
        aLiveSite(acl);

        assertEquals(List.of("ada@example.com"), sources.managerAddresses(SITE));
    }

    @Test
    void aSiteThatIsNotLiveHasNoManager() throws Exception {
        assertEquals(List.of(), sources.managerAddresses("other"));
    }

    @Test
    void theSiteIsReadInTheDefaultWorkspaceWithItsTitleAndItsLanguage() throws Exception {
        aSite("Digitall", "fr");

        DigestSite site = sources.site(SITE).orElseThrow();

        assertEquals(new DigestSite("Digitall", Locale.FRENCH, "www.digitall.example"), site);
        assertEquals(List.of("default null"), opened);
    }

    @Test
    void aSiteWithNoTitleIsNamedByItsKeyAndASiteWithNoLanguageIsInEnglish() throws Exception {
        aSite(" ", null);

        DigestSite site = sources.site(SITE).orElseThrow();

        assertEquals(SITE, site.title());
        assertEquals(Locale.ENGLISH, site.language());
    }

    @Test
    void aSiteThatIsGoneHasNoDigest() throws Exception {
        // a site that the sites service still knows, with no quarantine tree
        aSite("Digitall", "en");
        when(sessionWithNoLanguage.nodeExists(QuarantineTree.sitePath(SITE))).thenReturn(false);
        assertEquals(Optional.empty(), sources.site(SITE));

        // a quarantine tree whose site the sites service no longer knows
        aSite("Digitall", "en");
        when(sessionWithNoLanguage.nodeExists(QuarantineTree.sitePath("other"))).thenReturn(true);
        assertEquals(Optional.empty(), sources.site("other"));
    }

    @Test
    void theTitleOfAFormOfTheSiteIsReadInLiveInTheLanguage() throws Exception {
        form(session, FORM_PATH, true, "Nous contacter");

        assertEquals(Optional.of("Nous contacter"), sources.formTitle(SITE, FORM, Locale.FRENCH));
        assertEquals(List.of("live fr"), opened);
    }

    @Test
    void aFormWithNoTranslationInTheLanguageIsNamedByItsNode() throws Exception {
        when(session.getNodeByIdentifier(FORM)).thenThrow(new ItemNotFoundException(FORM));
        // a session with no language reads no translation: the title it may find is not of the language
        form(sessionWithNoLanguage, FORM_PATH, true, "Contact us");

        assertEquals(Optional.of("contact"), sources.formTitle(SITE, FORM, Locale.FRENCH));
        assertEquals(List.of("live fr", "live null"), opened);
    }

    @Test
    void aFormWithNoTitleIsNamedByItsNode() throws Exception {
        form(session, FORM_PATH, true, null);

        assertEquals(Optional.of("contact"), sources.formTitle(SITE, FORM, Locale.ENGLISH));
    }

    @Test
    void aNodeOfAnotherSiteOrNotAFormHasNoTitle() throws Exception {
        form(session, "/sites/other/home/contact", true, "Elsewhere");
        form(sessionWithNoLanguage, "/sites/other/home/contact", true, "Elsewhere");
        assertEquals(Optional.empty(), sources.formTitle(SITE, FORM, Locale.ENGLISH));

        form(session, FORM_PATH, false, "Not a form");
        form(sessionWithNoLanguage, FORM_PATH, false, "Not a form");
        assertEquals(Optional.empty(), sources.formTitle(SITE, FORM, Locale.ENGLISH));
    }

    @Test
    void aFormThatIsGoneHasNoTitle() throws Exception {
        when(session.getNodeByIdentifier(FORM)).thenThrow(new ItemNotFoundException(FORM));
        when(sessionWithNoLanguage.getNodeByIdentifier(FORM)).thenThrow(new ItemNotFoundException(FORM));

        assertEquals(Optional.empty(), sources.formTitle(SITE, FORM, Locale.ENGLISH));
    }
}
