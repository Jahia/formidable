package org.jahia.modules.formidable.quarantine.digest;

import org.jahia.modules.formidable.engine.api.FmdbMixin;
import org.jahia.modules.formidable.quarantine.store.JcrQuarantineSites;
import org.jahia.modules.formidable.quarantine.store.QuarantineTree;
import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRValueWrapper;
import org.jahia.services.content.decorator.JCRSiteNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.jcr.ItemNotFoundException;
import javax.jcr.RepositoryException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The site and its addresses, and the title of a form, as the digest reads them. */
class JcrDigestSourcesTest {

    private static final String SITE = "digitall";
    private static final String FORM = "6a1f0c3e-0000-4000-8000-000000000001";
    private static final String TITLE = "jcr:title";
    private static final String FORM_PATH = "/sites/" + SITE + "/home/contact";

    /** The session of the language, and the session with no language, which a form with no translation needs. */
    private JCRSessionWrapper session;
    private JCRSessionWrapper sessionWithNoLanguage;
    private JCRSiteNode siteNode;
    private final List<String> opened = new ArrayList<>();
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
        };
    }

    private static JCRValueWrapper value(String text) throws RepositoryException {
        JCRValueWrapper value = mock(JCRValueWrapper.class);
        when(value.getString()).thenReturn(text);
        return value;
    }

    private static <N extends JCRNodeWrapper> N withAddresses(N site, String... addresses) throws RepositoryException {
        JCRPropertyWrapper property = mock(JCRPropertyWrapper.class);
        JCRValueWrapper[] values = new JCRValueWrapper[addresses.length];
        for (int i = 0; i < addresses.length; i++) {
            values[i] = value(addresses[i]);
        }
        when(property.getValues()).thenReturn(values);
        when(site.isNodeType(JcrQuarantineSites.SITE_MIXIN)).thenReturn(true);
        when(site.hasProperty(ReviewDigestSender.ADDRESSES)).thenReturn(true);
        when(site.getProperty(ReviewDigestSender.ADDRESSES)).thenReturn(property);
        return site;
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
        siteNode = withAddresses(mock(JCRSiteNode.class), "a@example.com");
        when(siteNode.getTitle()).thenReturn(title);
        when(siteNode.getDefaultLanguage()).thenReturn(language);
        when(siteNode.getServerName()).thenReturn("www.digitall.example");
    }

    @Test
    void theAddressesAreEachValueOfTheSiteSettings() throws Exception {
        JCRNodeWrapper site = withAddresses(mock(JCRNodeWrapper.class), "a@example.com", "b@example.com");

        assertEquals(List.of("a@example.com", "b@example.com"), JcrDigestSources.addresses(site));
    }

    @Test
    void aSiteWithoutTheSettingsHasNoAddress() throws Exception {
        JCRNodeWrapper site = mock(JCRNodeWrapper.class);

        assertEquals(List.of(), JcrDigestSources.addresses(site));
    }

    @Test
    void theSiteIsReadInTheDefaultWorkspaceWithItsTitleItsLanguageAndItsAddresses() throws Exception {
        aSite("Digitall", "fr");

        DigestSite site = sources.site(SITE).orElseThrow();

        assertEquals(new DigestSite("Digitall", List.of("a@example.com"), Locale.FRENCH, "www.digitall.example"), site);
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
