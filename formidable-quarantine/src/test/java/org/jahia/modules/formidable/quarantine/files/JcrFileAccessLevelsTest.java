package org.jahia.modules.formidable.quarantine.files;

import org.jahia.modules.formidable.engine.api.FmdbMixin;
import org.jahia.modules.formidable.quarantine.store.JcrQuarantineSites;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.jcr.ItemNotFoundException;
import javax.jcr.RepositoryException;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The stored settings of the file access: the site setting on the site node with the site mixin, the form setting on
 * a form of that site with the policy mixin, and nothing for a node of another site or that is no form.
 */
class JcrFileAccessLevelsTest {

    private static final String SITE = "siteA";
    private static final String FORM = "6a1f0c3e-0000-4000-8000-000000000001";
    private static final String NONE = "none";

    private final JCRSessionWrapper session = mock(JCRSessionWrapper.class);
    private final JCRNodeWrapper site = mock(JCRNodeWrapper.class);
    private final JCRNodeWrapper form = mock(JCRNodeWrapper.class);

    @BeforeEach
    void setUp() throws RepositoryException {
        when(session.nodeExists("/sites/" + SITE)).thenReturn(true);
        when(session.getNode("/sites/" + SITE)).thenReturn(site);
        when(session.getNodeByIdentifier(FORM)).thenReturn(form);
        when(form.getPath()).thenReturn("/sites/" + SITE + "/contents/contact");
        when(form.isNodeType(FmdbMixin.FORM_ROOT)).thenReturn(true);
    }

    private static void setting(JCRNodeWrapper node, String value) throws RepositoryException {
        JCRPropertyWrapper property = mock(JCRPropertyWrapper.class);
        when(property.getString()).thenReturn(value);
        when(node.hasProperty(FileAccessSettings.PROPERTY)).thenReturn(true);
        when(node.getProperty(FileAccessSettings.PROPERTY)).thenReturn(property);
    }

    @Test
    void theSiteSettingIsReadOnASiteWithTheMixin() throws Exception {
        when(site.isNodeType(JcrQuarantineSites.SITE_MIXIN)).thenReturn(true);
        setting(site, NONE);

        assertEquals(NONE, JcrFileAccessLevels.siteSetting(session, SITE));
    }

    @Test
    void aSiteWithoutTheMixinOrTheSettingOrNodeSetsNone() throws Exception {
        setting(site, NONE);
        assertNull(JcrFileAccessLevels.siteSetting(session, SITE), "no mixin");
        assertNull(JcrFileAccessLevels.siteSetting(session, "otherSite"), "no node");
    }

    @Test
    void theFormSettingIsReadOnAFormOfTheSiteWithThePolicy() throws Exception {
        when(form.isNodeType(JcrFileAccessLevels.POLICY_MIXIN)).thenReturn(true);
        setting(form, NONE);

        assertEquals(Optional.of(NONE), JcrFileAccessLevels.formSetting(session, SITE, FORM));
    }

    @Test
    void aFormWithoutThePolicyInherits() throws Exception {
        assertEquals(Optional.of(""), JcrFileAccessLevels.formSetting(session, SITE, FORM));
    }

    @Test
    void aNodeOfAnotherSiteOrThatIsNoFormOrIsGoneIsNoFormOfTheSite() throws Exception {
        assertEquals(Optional.empty(), JcrFileAccessLevels.formSetting(session, "site", FORM), "a prefix of the path");
        when(form.isNodeType(FmdbMixin.FORM_ROOT)).thenReturn(false);
        assertEquals(Optional.empty(), JcrFileAccessLevels.formSetting(session, SITE, FORM), "not a form");
        when(session.getNodeByIdentifier(FORM)).thenThrow(new ItemNotFoundException(FORM));
        assertEquals(Optional.empty(), JcrFileAccessLevels.formSetting(session, SITE, FORM), "gone");
    }
}
