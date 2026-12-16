package org.jahia.modules.formidable.quarantine.store;

import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeIteratorWrapper;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;
import javax.jcr.Value;
import javax.jcr.ValueFactory;
import javax.jcr.ValueFormatException;
import javax.jcr.query.Query;
import javax.jcr.query.QueryResult;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Deque;
import java.util.List;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The sites of the quarantine, read with a mocked system session. */
class JcrQuarantineSitesTest {

    private static final Instant NOW = Instant.parse("2026-11-25T12:00:00Z");
    private static final String ROOT_A = "/sites/siteA/formidable-quarantine";

    private JCRSessionWrapper session;
    private final List<String> workspaces = new ArrayList<>();
    private final List<String> statements = new ArrayList<>();
    /** The queries that the store created, in order, and whether each finds a row. */
    private final List<Query> queries = new ArrayList<>();
    private final Deque<Boolean> hits = new ArrayDeque<>();
    private final Value heldValue = mock(Value.class);
    private final Value checkingValue = mock(Value.class);
    private final Value nowValue = mock(Value.class);
    private final ValueFactory values = mock(ValueFactory.class);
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
            Query createQuery(JCRSessionWrapper querySession, String statement) throws RepositoryException {
                statements.add(statement);
                Query query = mock(Query.class);
                QueryResult result = mock(QueryResult.class);
                NodeIterator rows = mock(NodeIterator.class);
                when(query.execute()).thenReturn(result);
                when(result.getNodes()).thenReturn(rows);
                when(rows.hasNext()).thenReturn(hits.removeFirst());
                queries.add(query);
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

    private static final String SELECT = "SELECT * FROM [fmdbq:heldSubmission] AS held"
            + " WHERE ISDESCENDANTNODE(held, '/sites/siteA/formidable-quarantine')";
    private static final String ORDER = " ORDER BY held.[createdAt] ASC";
    private static final String DUE = SELECT + " AND (held.[state] = $state0 OR held.[state] = $state1)"
            + " AND held.[nextAttempt] <= $now ORDER BY held.[nextAttempt] ASC, held.[createdAt] ASC";
    private static final String NO_ATTEMPT = SELECT + " AND (held.[state] = $state0)"
            + " AND NOT held.[nextAttempt] IS NOT NULL" + ORDER;

    /** The tree of site A exists, and its queries find a row or not, in their order. */
    private void treeWithHits(Boolean... found) throws RepositoryException {
        when(session.nodeExists(ROOT_A)).thenReturn(true);
        when(session.getValueFactory()).thenReturn(values);
        when(values.createValue(HeldStates.HELD)).thenReturn(heldValue);
        when(values.createValue(HeldStates.CHECKING)).thenReturn(checkingValue);
        when(values.createValue(any(Calendar.class))).thenReturn(nowValue);
        hits.addAll(List.of(found));
    }

    @Test
    void theGateRunsTheDueQueriesOfThePass() throws Exception {
        treeWithHits(false, false, false);

        sites.anyDue("siteA", NOW);

        List<String> ofThePass = JcrHeldQueries.dueQueries("siteA", null, false).stream()
                .map(JcrHeldQueries.DueQuery::statement).toList();
        assertEquals(ofThePass, statements);
    }

    @Test
    void aHeldOrCheckingSubmissionWhoseNextAttemptHasComeIsFoundByOneBoundedQuery() throws Exception {
        treeWithHits(true);

        assertTrue(sites.anyDue("siteA", NOW));

        assertEquals(List.of(DUE), statements);
        Query due = queries.get(0);
        verify(due).bindValue("state0", checkingValue);
        verify(due).bindValue("state1", heldValue);
        verify(due).bindValue("now", nowValue);
        verify(due).setLimit(1);
        ArgumentCaptor<Calendar> now = ArgumentCaptor.forClass(Calendar.class);
        verify(values).createValue(now.capture());
        assertEquals(NOW.toEpochMilli(), now.getValue().getTimeInMillis());
    }

    @Test
    void aCheckingSubmissionWithNoNextAttemptIsFoundByASecondQueryThatKeepsItsNotOutOfAnyOr() throws Exception {
        treeWithHits(false, true);

        assertTrue(sites.anyDue("siteA", NOW));

        assertEquals(List.of(DUE, NO_ATTEMPT), statements);
        Query noAttempt = queries.get(1);
        verify(noAttempt).bindValue("state0", checkingValue);
        verify(noAttempt, never()).bindValue(eq("now"), any());
        verify(noAttempt).setLimit(1);
    }

    @Test
    void aHeldSubmissionWithNoNextAttemptIsFoundByAThirdQuery() throws Exception {
        treeWithHits(false, false, true);

        assertTrue(sites.anyDue("siteA", NOW));

        assertEquals(List.of(DUE, NO_ATTEMPT, NO_ATTEMPT), statements);
        Query noAttempt = queries.get(2);
        verify(noAttempt).bindValue("state0", heldValue);
        verify(noAttempt).setLimit(1);
    }

    @Test
    void aSiteWithNoSubmissionToTakeIsNotDue() throws Exception {
        treeWithHits(false, false, false);

        assertFalse(sites.anyDue("siteA", NOW));
        assertEquals(List.of(DUE, NO_ATTEMPT, NO_ATTEMPT), statements);
    }

    /** Jahia accepts a site key of any length, and the characters that its configuration adds. */
    @Test
    void aSiteKeyThatJahiaAcceptsIsQueriedWithItsQuotesDoubled() throws Exception {
        for (String key : List.of("a".repeat(70), "site.a", "o'site")) {
            statements.clear();
            when(session.nodeExists("/sites/" + key + "/formidable-quarantine")).thenReturn(true);
            treeWithHits(true);

            assertTrue(sites.anyDue(key, NOW), key);

            String root = "/sites/" + key.replace("'", "''") + "/formidable-quarantine";
            assertEquals(List.of(DUE.replace("/sites/siteA/formidable-quarantine", root)), statements, key);
        }
    }
}
