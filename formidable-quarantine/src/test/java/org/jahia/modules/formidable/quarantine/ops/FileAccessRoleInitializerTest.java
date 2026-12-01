package org.jahia.modules.formidable.quarantine.ops;

import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The role of the file access at activation: a site role with the file permission alone and no privileged access,
 * created when missing; a role that exists is never changed.
 */
class FileAccessRoleInitializerTest {

    private final JCRSessionWrapper session = mock(JCRSessionWrapper.class);

    @Test
    void aMissingRoleIsCreatedAsASiteRoleWithTheFilePermissionAloneAndNoPrivilegedAccess() throws Exception {
        JCRNodeWrapper roles = mock(JCRNodeWrapper.class);
        JCRNodeWrapper role = mock(JCRNodeWrapper.class);
        JCRNodeWrapper translation = mock(JCRNodeWrapper.class);
        when(session.getNode("/roles")).thenReturn(roles);
        when(roles.addNode(Managers.FILE_ROLE, "jnt:role")).thenReturn(role);
        when(role.getOrCreateI18N(any(Locale.class))).thenReturn(translation);

        FileAccessRoleInitializer.ensureRole(session);

        verify(session).checkout(roles);
        verify(role).setProperty(ManagerRoleInitializer.PERMISSION_NAMES, new String[]{Managers.FILE_PERMISSION});
        verify(role).setProperty(ManagerRoleInitializer.ROLE_GROUP, ManagerRoleInitializer.SITE_ROLE);
        verify(role).setProperty(ManagerRoleInitializer.NODE_TYPES, new String[]{ManagerRoleInitializer.SITE_TYPE});
        verify(role).setProperty(ManagerRoleInitializer.PRIVILEGED_ACCESS, false);
        verify(role, never()).setProperty(ManagerRoleInitializer.PRIVILEGED_ACCESS, true);
        // en, fr, de, es
        verify(translation, times(4)).setProperty(eq("jcr:title"), anyString());
        verify(session).save();
    }

    @Test
    void aRoleThatExistsIsLeftAsItIs() throws Exception {
        when(session.nodeExists(FileAccessRoleInitializer.ROLE_PATH)).thenReturn(true);

        FileAccessRoleInitializer.ensureRole(session);

        verify(session, never()).getNode(anyString());
        verify(session, never()).checkout(any(JCRNodeWrapper.class));
        verify(session, never()).save();
    }

    @Test
    void theRoleOfAManagerDoesNotGrantTheFilePermission() throws Exception {
        JCRNodeWrapper roles = mock(JCRNodeWrapper.class);
        JCRNodeWrapper role = mock(JCRNodeWrapper.class);
        JCRNodeWrapper translation = mock(JCRNodeWrapper.class);
        when(session.getNode("/roles")).thenReturn(roles);
        when(roles.addNode(Managers.ROLE, "jnt:role")).thenReturn(role);
        when(role.getOrCreateI18N(any(Locale.class))).thenReturn(translation);

        ManagerRoleInitializer.ensureRole(session);

        verify(role).setProperty(ManagerRoleInitializer.PERMISSION_NAMES, new String[]{Managers.PERMISSION,
                ManagerRoleInitializer.JCONTENT_ACCESS, ManagerRoleInitializer.ADDITIONAL_ACCORDION});
    }
}
