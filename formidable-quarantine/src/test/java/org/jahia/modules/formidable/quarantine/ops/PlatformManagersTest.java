package org.jahia.modules.formidable.quarantine.ops;

import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.usermanager.JahiaGroupManagerService;
import org.jahia.services.usermanager.JahiaUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import javax.jcr.AccessDeniedException;
import javax.jcr.PathNotFoundException;
import javax.jcr.RepositoryException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The check on the live site node: a site, then a server administrator or the permission on it. A site with no live
 * node, or one the user cannot read, gives no permission; any other failure of the repository is thrown.
 */
class PlatformManagersTest {

    private static final String SITE_PATH = "/sites/siteA";

    private static JCRNodeWrapper node(boolean site, boolean permission) throws Exception {
        JCRNodeWrapper node = mock(JCRNodeWrapper.class);
        when(node.isNodeType("jnt:virtualsite")).thenReturn(site);
        when(node.hasPermission(Managers.PERMISSION)).thenReturn(permission);
        return node;
    }

    private static JCRSessionWrapper sessionThatThrows(RepositoryException failure) throws Exception {
        JCRSessionWrapper session = mock(JCRSessionWrapper.class);
        when(session.getNode(SITE_PATH)).thenThrow(failure);
        return session;
    }

    @Test
    void aHolderOfThePermissionOnTheSiteManagesIt() throws Exception {
        assertTrue(PlatformManagers.mayManage(node(true, true), false));
        assertFalse(PlatformManagers.mayManage(node(true, false), false), "no permission");
    }

    @Test
    void theFileAccessNeedsBothPermissionsOnTheSite() throws Exception {
        JCRNodeWrapper both = node(true, true);
        when(both.hasPermission(Managers.FILE_PERMISSION)).thenReturn(true);
        JCRNodeWrapper fileOnly = node(true, false);
        when(fileOnly.hasPermission(Managers.FILE_PERMISSION)).thenReturn(true);

        assertTrue(PlatformManagers.holds(both, false, Managers.PERMISSION, Managers.FILE_PERMISSION));
        assertFalse(PlatformManagers.holds(node(true, true), false, Managers.PERMISSION, Managers.FILE_PERMISSION),
                "a manager without the file permission");
        assertFalse(PlatformManagers.holds(fileOnly, false, Managers.PERMISSION, Managers.FILE_PERMISSION),
                "the file permission without the manager permission");
    }

    @Test
    void aServerAdministratorHasTheFileAccessOfASiteThatExists() throws Exception {
        assertTrue(PlatformManagers.holds(node(true, false), true, Managers.PERMISSION, Managers.FILE_PERMISSION));
        assertFalse(PlatformManagers.holds(node(false, true), true, Managers.PERMISSION, Managers.FILE_PERMISSION));
    }

    @Test
    void theFileAccessIsCheckedInTheLiveSessionOfTheCurrentUser() throws Exception {
        FakeRequest request = new FakeRequest();
        JCRNodeWrapper site = node(true, true);
        when(request.session.getNode(SITE_PATH)).thenReturn(site);

        assertFalse(new PlatformManagers(request).mayAccessFiles("siteA"), "the manager permission alone");
        when(site.hasPermission(Managers.FILE_PERMISSION)).thenReturn(true);
        assertTrue(new PlatformManagers(request).mayAccessFiles("siteA"));
        assertEquals(List.of("live", "live"), request.workspaces);
    }

    @Test
    void aServerAdministratorManagesASiteThatExistsAndNothingElse() throws Exception {
        assertTrue(PlatformManagers.mayManage(node(true, false), true));
        assertFalse(PlatformManagers.mayManage(node(false, true), true), "a node that is not a site");
    }

    /** A request of a user who is not a server administrator, whose live session reads the site with the permission. */
    private static class FakeRequest implements PlatformManagers.Request {
        final List<String> workspaces = new ArrayList<>();
        final JahiaUser user = mock(JahiaUser.class);
        final JCRSessionWrapper session = mock(JCRSessionWrapper.class);
        final JahiaGroupManagerService groups = mock(JahiaGroupManagerService.class);

        @Override
        public JahiaUser currentUser() {
            return user;
        }

        @Override
        public JCRSessionWrapper currentUserSession(String workspace) {
            workspaces.add(workspace);
            return session;
        }

        @Override
        public JahiaGroupManagerService groups() {
            return groups;
        }
    }

    @Test
    void theNodeOfTheSiteIsReadInTheLiveSessionOfTheCurrentUser() throws Exception {
        FakeRequest request = new FakeRequest();
        JCRNodeWrapper site = node(true, true);
        when(request.session.getNode(SITE_PATH)).thenReturn(site);

        assertTrue(new PlatformManagers(request).mayManage("siteA"));

        assertEquals(List.of("live"), request.workspaces, "the sessions asked for");
    }

    /** Every key that names a site node is checked on that node, with the permission: a dot, a quote, 70 characters. */
    @ParameterizedTest
    @MethodSource("keysThatJahiaAccepts")
    void theSiteOfAnyKeyThatNamesANodeIsCheckedForThePermission(String siteKey) throws Exception {
        FakeRequest request = new FakeRequest();
        JCRNodeWrapper site = node(true, false);
        when(request.session.getNode("/sites/" + siteKey)).thenReturn(site);
        PlatformManagers managers = new PlatformManagers(request);

        assertFalse(managers.mayManage(siteKey), "the site, without the permission");
        when(site.hasPermission(Managers.PERMISSION)).thenReturn(true);
        assertTrue(managers.mayManage(siteKey), "the site, with the permission");
        assertEquals(List.of("live", "live"), request.workspaces);
    }

    static Stream<String> keysThatJahiaAccepts() {
        return Stream.of("site.a", "o'site", "a".repeat(70));
    }

    @Test
    void aKeyThatIsNotASiteKeyManagesNothingAndOpensNoSession() throws Exception {
        FakeRequest request = new FakeRequest();
        JCRNodeWrapper site = node(true, true);
        when(request.session.getNode(anyString())).thenReturn(site);
        PlatformManagers managers = new PlatformManagers(request);

        assertFalse(managers.mayManage("siteA/../siteB"));
        assertFalse(managers.mayManage(".."));
        assertFalse(managers.mayManage("site:A"));
        assertFalse(managers.mayManage(""));
        assertFalse(managers.mayAccessFiles(null));
        assertEquals(List.of(), request.workspaces);
    }

    @Test
    void aRequestWithNoUserManagesNothingAndOpensNoSession() {
        FakeRequest request = new FakeRequest() {
            @Override
            public JahiaUser currentUser() {
                return null;
            }
        };

        assertFalse(new PlatformManagers(request).mayManage("siteA"));
        assertEquals(List.of(), request.workspaces);
    }

    @Test
    void aSiteWithNoLiveNodeHasNoManager() throws Exception {
        assertFalse(PlatformManagers.mayManage(sessionThatThrows(new PathNotFoundException(SITE_PATH)), "siteA", true));
    }

    @Test
    void aSiteTheUserCannotReadHasTheUserForNoManager() throws Exception {
        assertFalse(PlatformManagers.mayManage(sessionThatThrows(new AccessDeniedException(SITE_PATH)), "siteA",
                false));
    }

    @Test
    void anyOtherFailureOfTheRepositoryIsThrownAndNeverReadAsNotAManager() throws Exception {
        JCRSessionWrapper session = sessionThatThrows(new RepositoryException("the repository is down"));

        assertThrows(IllegalStateException.class, () -> PlatformManagers.mayManage(session, "siteA", false));
    }

    @Test
    void aFailureOfTheCheckOfTheFileAccessNamesBothPermissions() throws Exception {
        JCRSessionWrapper session = sessionThatThrows(new RepositoryException("the repository is down"));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> PlatformManagers.holds(session, "siteA", false, Managers.PERMISSION, Managers.FILE_PERMISSION));

        assertTrue(failure.getMessage().contains(Managers.PERMISSION), failure.getMessage());
        assertTrue(failure.getMessage().contains(Managers.FILE_PERMISSION), failure.getMessage());
        assertEquals(RepositoryException.class, failure.getCause().getClass(), "the failure keeps its cause");
    }
}
