package org.jahia.modules.formidable.quarantine.digest;

import org.jahia.modules.formidable.engine.api.FmdbMixin;
import org.jahia.modules.formidable.quarantine.store.JcrQuarantineSites;
import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRValueWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.jcr.ItemNotFoundException;
import javax.jcr.RepositoryException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The addresses of a site and the title of a form, as the digest reads them. */
class JcrDigestSourcesTest {

    private static final String SITE = "digitall";
    private static final String FORM = "6a1f0c3e-0000-4000-8000-000000000001";
    private static final String TITLE = "jcr:title";

    private JCRSessionWrapper session;
    private JcrDigestSources sources;

    @BeforeEach
    void setUp() {
        session = mock(JCRSessionWrapper.class);
        sources = new JcrDigestSources() {
            @Override
            <T> T inSystemSession(String workspace, Locale language, JCRCallback<T> callback)
                    throws RepositoryException {
                return callback.doInJCR(session);
            }
        };
    }

    private static JCRValueWrapper value(String text) throws RepositoryException {
        JCRValueWrapper value = mock(JCRValueWrapper.class);
        when(value.getString()).thenReturn(text);
        return value;
    }

    private JCRNodeWrapper form(String path, boolean isForm, String title) throws RepositoryException {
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
        when(session.getNodeByIdentifier(FORM)).thenReturn(form);
        return form;
    }

    @Test
    void theAddressesAreEachValueOfTheSiteSettings() throws Exception {
        JCRNodeWrapper site = mock(JCRNodeWrapper.class);
        JCRPropertyWrapper property = mock(JCRPropertyWrapper.class);
        JCRValueWrapper first = value("a@example.com");
        JCRValueWrapper second = value("b@example.com");
        when(property.getValues()).thenReturn(new JCRValueWrapper[]{first, second});
        when(site.isNodeType(JcrQuarantineSites.SITE_MIXIN)).thenReturn(true);
        when(site.hasProperty(ReviewDigestSender.ADDRESSES)).thenReturn(true);
        when(site.getProperty(ReviewDigestSender.ADDRESSES)).thenReturn(property);

        assertEquals(List.of("a@example.com", "b@example.com"), JcrDigestSources.addresses(site));
    }

    @Test
    void aSiteWithoutTheSettingsHasNoAddress() throws Exception {
        JCRNodeWrapper site = mock(JCRNodeWrapper.class);

        assertEquals(List.of(), JcrDigestSources.addresses(site));
    }

    @Test
    void theTitleOfAFormOfTheSiteIsReadInTheLanguage() throws Exception {
        form("/sites/" + SITE + "/home/contact", true, "Contact us");

        assertEquals(Optional.of("Contact us"), sources.formTitle(SITE, FORM, Locale.ENGLISH));
    }

    @Test
    void aFormWithNoTitleIsNamedByItsNode() throws Exception {
        form("/sites/" + SITE + "/home/contact", true, null);

        assertEquals(Optional.of("contact"), sources.formTitle(SITE, FORM, Locale.ENGLISH));
    }

    @Test
    void aNodeOfAnotherSiteOrNotAFormHasNoTitle() throws Exception {
        form("/sites/other/home/contact", true, "Elsewhere");
        assertEquals(Optional.empty(), sources.formTitle(SITE, FORM, Locale.ENGLISH));

        form("/sites/" + SITE + "/home/contact", false, "Not a form");
        assertEquals(Optional.empty(), sources.formTitle(SITE, FORM, Locale.ENGLISH));
    }

    @Test
    void aFormThatIsGoneHasNoTitle() throws Exception {
        when(session.getNodeByIdentifier(FORM)).thenThrow(new ItemNotFoundException(FORM));

        assertEquals(Optional.empty(), sources.formTitle(SITE, FORM, Locale.ENGLISH));
    }
}
