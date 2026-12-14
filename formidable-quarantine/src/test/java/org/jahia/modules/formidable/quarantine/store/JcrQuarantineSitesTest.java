package org.jahia.modules.formidable.quarantine.store;

import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeIteratorWrapper;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.Property;
import javax.jcr.RepositoryException;
import javax.jcr.Value;
import javax.jcr.ValueFactory;
import javax.jcr.ValueFormatException;
import javax.jcr.query.Query;
import javax.jcr.query.QueryResult;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The sites of the quarantine, read with a mocked system session. */
class JcrQuarantineSitesTest {

    private static final Instant NOW = Instant.parse("2026-11-25T12:00:00Z");
    private static final String ROOT_A = "/sites/siteA/formidable-quarantine";

    private JCRSessionWrapper session;
    private final List<String> workspaces = new ArrayList<>();
    private final List<String> statements = new ArrayList<>();
    private final Query query = mock(Query.class);
    private JcrQuarantineSites sites;

    @BeforeEach
    void setUp() {
        session = mock(JCRSessionWrapper.class);
        sites = new JcrQuarantineSites() {
            @Override
            <T> T inSystemSession(String workspace, JCRCallback<T> callback) throws RepositoryException {
                workspaces.add(workspace);
                return callback.doInJCR(session);
            }

            @Override
            Query createQuery(JCRSessionWrapper querySession, String statement) {
                statements.add(statement);
                return query;
            }
        };
    }

    private static JCRNodeWrapper site(String name, String rootType) throws RepositoryException {
        JCRNodeWrapper site = mock(JCRNodeWrapper.class);
        when(site.getName()).thenReturn(name);
        if (rootType != null) {
            JCRNodeWrapper root = mock(JCRNodeWrapper.class);
            when(root.isNodeType(QuarantineTree.ROOT_TYPE)).thenReturn(QuarantineTree.ROOT_TYPE.equals(rootType));
            when(site.hasNode(QuarantineTree.ROOT_NAME)).thenReturn(true);
            when(site.getNode(QuarantineTree.ROOT_NAME)).thenReturn(root);
        }
        return site;
    }

    private void sitesNode(JCRNodeWrapper... children) throws RepositoryException {
        JCRNodeWrapper sitesNode = mock(JCRNodeWrapper.class);
        JCRNodeIteratorWrapper iterator = mock(JCRNodeIteratorWrapper.class);
        when(iterator.iterator()).thenReturn(List.of(children).iterator());
        when(sitesNode.getNodes()).thenReturn(iterator);
        when(session.nodeExists("/sites")).thenReturn(true);
        when(session.getNode("/sites")).thenReturn(sitesNode);
    }

    private JCRNodeWrapper siteSettings(boolean mixin, Long days) throws RepositoryException {
        JCRNodeWrapper site = mock(JCRNodeWrapper.class);
        when(session.nodeExists("/sites/siteA")).thenReturn(true);
        when(session.getNode("/sites/siteA")).thenReturn(site);
        when(site.isNodeType(JcrQuarantineSites.SITE_MIXIN)).thenReturn(mixin);
        when(site.hasProperty(JcrQuarantineSites.RETENTION_DAYS)).thenReturn(days != null);
        if (days != null) {
            JCRPropertyWrapper property = mock(JCRPropertyWrapper.class);
            when(property.getLong()).thenReturn(days);
            when(site.getProperty(JcrQuarantineSites.RETENTION_DAYS)).thenReturn(property);
        }
        return site;
    }

    @Test
    void noSitesNodeMeansNoSite() throws Exception {
        assertEquals(List.of(), sites.withTree());
        assertEquals(List.of("live"), workspaces);
    }

    @Test
    void onlyASiteWhoseRootIsAQuarantineRootIsListed() throws Exception {
        sitesNode(site("siteA", QuarantineTree.ROOT_TYPE), site("siteB", "jnt:contentFolder"), site("siteC", null));

        assertEquals(List.of("siteA"), sites.withTree());
    }

    @Test
    void theRetentionOfASiteIsReadFromTheDefaultWorkspaceWhenItsMixinSetsIt() throws Exception {
        siteSettings(true, 7L);

        assertEquals(OptionalLong.of(7), sites.retentionDays("siteA"));
        assertEquals(List.of("default"), workspaces);
    }

    @Test
    void aSiteWithNoSettingSetsNoRetention() throws Exception {
        assertEquals(OptionalLong.empty(), sites.retentionDays("siteA"));
        siteSettings(false, 7L);
        assertEquals(OptionalLong.empty(), sites.retentionDays("siteA"));
        siteSettings(true, null);
        assertEquals(OptionalLong.empty(), sites.retentionDays("siteA"));
    }

    @Test
    void aRetentionThatIsNotANumberIsAnErrorOfTheStore() throws Exception {
        JCRNodeWrapper site = siteSettings(true, 7L);
        JCRPropertyWrapper invalid = mock(JCRPropertyWrapper.class);
        when(invalid.getLong()).thenThrow(new ValueFormatException("not a long"));
        when(site.getProperty(JcrQuarantineSites.RETENTION_DAYS)).thenReturn(invalid);

        assertThrows(QuarantineStoreException.class, () -> sites.retentionDays("siteA"));
    }

    @Test
    void aSiteWithNoTreeHasNoDueSubmissionAndRunsNoQuery() throws Exception {
        assertFalse(sites.anyDue("siteA", NOW));

        assertEquals(List.of(), statements);
    }

    /** The query of the site finds these submissions, each with its state and its next attempt or none. */
    private void found(Node... held) throws RepositoryException {
        when(session.nodeExists(ROOT_A)).thenReturn(true);
        QueryResult result = mock(QueryResult.class);
        NodeIterator found = mock(NodeIterator.class);
        ValueFactory values = mock(ValueFactory.class);
        when(query.execute()).thenReturn(result);
        when(result.getNodes()).thenReturn(found);
        List<Node> nodes = List.of(held);
        int[] next = {0};
        when(found.hasNext()).thenAnswer(call -> next[0] < nodes.size());
        when(found.nextNode()).thenAnswer(call -> nodes.get(next[0]++));
        when(session.getValueFactory()).thenReturn(values);
        when(values.createValue(HeldStates.HELD)).thenReturn(mock(Value.class));
        when(values.createValue(HeldStates.CHECKING)).thenReturn(mock(Value.class));
    }

    private static Node held(String state, Instant nextAttempt) throws RepositoryException {
        Node node = mock(Node.class);
        Property stateProperty = mock(Property.class);
        when(stateProperty.getString()).thenReturn(state);
        when(node.hasProperty(QuarantineTree.STATE)).thenReturn(true);
        when(node.getProperty(QuarantineTree.STATE)).thenReturn(stateProperty);
        when(node.hasProperty(QuarantineTree.NEXT_ATTEMPT)).thenReturn(nextAttempt != null);
        if (nextAttempt != null) {
            Calendar at = Calendar.getInstance();
            at.setTimeInMillis(nextAttempt.toEpochMilli());
            Property next = mock(Property.class);
            when(next.getDate()).thenReturn(at);
            when(node.getProperty(QuarantineTree.NEXT_ATTEMPT)).thenReturn(next);
        }
        return node;
    }

    @Test
    void theDueQueryNamesTheRootOfTheSiteBindsTheTwoStatesAndHoldsNoNot() throws Exception {
        found(held(HeldStates.HELD, null));

        assertTrue(sites.anyDue("siteA", NOW));

        String statement = String.format(JcrQuarantineSites.DUE_QUERY, ROOT_A);
        assertEquals(List.of(statement), statements);
        // the query engine of Jahia drops a whole OR that holds a NOT: no NOT, whatever the form of the query
        assertFalse(statement.toUpperCase(Locale.ROOT).contains("NOT "), statement);
        verify(query).bindValue(eq("held"), any());
        verify(query).bindValue(eq("checking"), any());
    }

    @Test
    void aCheckingSubmissionWhoseNextAttemptHasComeIsDue() throws Exception {
        found(held(HeldStates.CHECKING, NOW.minusSeconds(60)));

        assertTrue(sites.anyDue("siteA", NOW));
    }

    @Test
    void aCheckingSubmissionWhoseNextAttemptIsNowIsDue() throws Exception {
        found(held(HeldStates.CHECKING, NOW));

        assertTrue(sites.anyDue("siteA", NOW));
    }

    @Test
    void aCheckingSubmissionWithNoNextAttemptIsDue() throws Exception {
        found(held(HeldStates.CHECKING, null));

        assertTrue(sites.anyDue("siteA", NOW));
    }

    @Test
    void aCheckingSubmissionWhoseNextAttemptIsAheadIsNotDue() throws Exception {
        found(held(HeldStates.CHECKING, NOW.plusSeconds(60)));

        assertFalse(sites.anyDue("siteA", NOW));
    }

    @Test
    void aSiteIsDueWhenOneOfItsSubmissionsIsDue() throws Exception {
        found(held(HeldStates.CHECKING, NOW.plusSeconds(60)), held(HeldStates.CHECKING, NOW.minusSeconds(1)));

        assertTrue(sites.anyDue("siteA", NOW));
    }

    @Test
    void aSiteWithNoSubmissionToTakeIsNotDue() throws Exception {
        found();

        assertFalse(sites.anyDue("siteA", NOW));
    }
}
