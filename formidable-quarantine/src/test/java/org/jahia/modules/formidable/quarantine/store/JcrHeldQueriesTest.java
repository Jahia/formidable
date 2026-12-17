package org.jahia.modules.formidable.quarantine.store;

import org.junit.jupiter.api.Test;

import javax.jcr.RepositoryException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The queries of the held submissions: the statement, the values bound to it, and the page. The run of a statement on
 * the repository is covered by the Cypress specs alone (90 and the helpers of 97 to 99).
 */
class JcrHeldQueriesTest {

    private static final String FORM = "6a1f0c3e-0000-4000-8000-000000000001";

    /** A runner that records each statement with its values, and answers a total. */
    private static class RecordingRunner implements JcrHeldQueries.Runner {
        long total = 3;
        final List<String> statements = new ArrayList<>();
        final List<Map<String, String>> values = new ArrayList<>();
        final List<int[]> pages = new ArrayList<>();
        /** The time bound to each statement of {@code records}, or null. */
        final List<Instant> times = new ArrayList<>();
        /** What the repository answers for a page: below the root of the site, whatever site each record names. */
        List<HeldRecord> found = List.of();

        @Override
        public long count(String statement, Map<String, String> bound) {
            statements.add(statement);
            values.add(new LinkedHashMap<>(bound));
            return total;
        }

        @Override
        public List<HeldRecord> page(String statement, Map<String, String> bound, int offset, int limit) {
            statements.add(statement);
            values.add(new LinkedHashMap<>(bound));
            pages.add(new int[]{offset, limit});
            return found;
        }

        @Override
        public List<String> formIds(String statement) {
            statements.add(statement);
            return List.of(FORM);
        }

        @Override
        public List<HeldRecord> records(String statement, Map<String, String> bound, Instant now, int offset,
                                        int limit) throws RepositoryException {
            statements.add(statement);
            values.add(new LinkedHashMap<>(bound));
            times.add(now);
            pages.add(new int[]{offset, limit});
            return found;
        }
    }

    @Test
    void theFormsAreTheFoldersBelowTheRootOfTheSite() throws Exception {
        RecordingRunner runner = new RecordingRunner();

        assertEquals(List.of(FORM), new JcrHeldQueries(runner).formIds("siteA"));
        assertEquals(List.of("SELECT * FROM [" + QuarantineTree.FORM_TYPE + "] AS form"
                + " WHERE ISCHILDNODE(form, '/sites/siteA/formidable-quarantine')"), runner.statements);
        assertThrows(IllegalArgumentException.class, () -> JcrHeldQueries.formsStatement("a/b"));
    }

    @Test
    void theStatementSelectsTheHeldSubmissionsBelowTheRootThatNameTheSiteOldestFirst() {
        String statement = JcrHeldQueries.statement("siteA", true, 2);

        assertEquals("SELECT * FROM [" + QuarantineTree.HELD_TYPE + "] AS held"
                + " WHERE ISDESCENDANTNODE(held, '/sites/siteA/formidable-quarantine')"
                + " AND held.[" + QuarantineTree.FORM_ID + "] = $form"
                + " AND (held.[" + QuarantineTree.STATE + "] = $state0 OR held.[" + QuarantineTree.STATE + "] = $state1)"
                + " ORDER BY held.[" + QuarantineTree.CREATED_AT + "] ASC", statement);
        assertTrue(JcrHeldQueries.statement("siteA", false, 0, true).endsWith(
                " ORDER BY held.[" + QuarantineTree.CREATED_AT + "] DESC"), "the newest first");
        assertFalse(JcrHeldQueries.statement("siteA", false, 0).contains("$form"), "no form");
        assertFalse(JcrHeldQueries.statement("siteA", false, 0).contains("$state"), "no state");
    }

    /** The CND declares the site key of a held submission indexed=no: a constraint on it would match nothing. */
    @Test
    void noStatementConstrainsTheSiteKeyThatTheIndexLeavesOut() {
        for (String statement : List.of(JcrHeldQueries.statement("siteA", true, 2),
                JcrHeldQueries.statement("siteA", false, 0), JcrHeldQueries.statement("siteA", false, 1))) {
            assertFalse(statement.contains("[" + QuarantineTree.SITE_KEY + "]"), statement);
        }
    }

    @Test
    void aPageKeepsTheRecordsThatNameTheSiteOnly() throws Exception {
        HeldRecord ofTheSite = heldOf("siteA");
        RecordingRunner runner = new RecordingRunner();
        runner.found = List.of(heldOf("siteB"), ofTheSite, heldOf(null));

        List<HeldRecord> page = new JcrHeldQueries(runner).page("siteA", null, Set.of(), 0, 25, false);

        assertEquals(List.of(ofTheSite), page);
    }

    private static HeldRecord heldOf(String siteKey) {
        return new HeldRecord("/sites/siteA/formidable-quarantine/" + FORM + "/2026/11/19/held-" + siteKey, FORM,
                siteKey, "held", Instant.parse("2026-11-19T10:00:00Z"), 0, null, 0, List.of(), List.of(), true,
                List.of(), null);
    }

    @Test
    void aSiteKeyThatCannotNameANodeIsRefused() {
        for (String key : Arrays.asList(null, "", ".", "..", "a/b", "a:b", "a[1]", "a|b", "a*")) {
            assertThrows(IllegalArgumentException.class, () -> JcrHeldQueries.statement(key, false, 0), key);
        }
    }

    @Test
    void everyValueOfTheCallerIsBoundAndNeverWrittenInTheStatement() throws Exception {
        RecordingRunner runner = new RecordingRunner();
        String form = FORM;

        JcrHeldQueries queries = new JcrHeldQueries(runner);
        queries.count("siteA", form, Set.of("rejected", "needsReview"));
        queries.page("siteA", form, Set.of("rejected", "needsReview"), 0, 25, false);

        Map<String, String> bound = Map.of("form", form, "state0", "needsReview", "state1", "rejected");
        assertEquals(List.of(bound, bound), runner.values);
        runner.statements.forEach(statement -> {
            assertFalse(statement.contains(form), "the form in the statement");
            assertFalse(statement.contains("needsReview"), "a state in the statement");
            assertFalse(statement.contains("= 'siteA'"), "the site key as a compared literal");
        });
    }

    @Test
    void thePageAsksForItsOffsetAndLimitAndAPageOfNoItemRunsNoQuery() throws Exception {
        RecordingRunner runner = new RecordingRunner();
        JcrHeldQueries queries = new JcrHeldQueries(runner);

        queries.page("siteA", null, Set.of(), 1, 2, false);
        assertEquals(List.of(1, 2), List.of(runner.pages.get(0)[0], runner.pages.get(0)[1]));

        runner.pages.clear();
        assertTrue(queries.page("siteA", null, Set.of(), 0, 0, false).isEmpty());
        assertTrue(runner.pages.isEmpty(), "no page query for a limit of 0");
    }

    @Test
    void aPageAskedNewestFirstRunsTheStatementInDescendingOrder() throws Exception {
        RecordingRunner runner = new RecordingRunner();
        JcrHeldQueries queries = new JcrHeldQueries(runner);
        String descending = " ORDER BY held.[" + QuarantineTree.CREATED_AT + "] DESC";

        queries.page("siteA", null, Set.of(), 0, 25, true);
        queries.page("siteA", null, Set.of(), 0, 25, false);

        assertTrue(runner.statements.get(0).endsWith(descending), runner.statements.get(0));
        assertFalse(runner.statements.get(1).endsWith(descending), runner.statements.get(1));
    }

    @Test
    void aCountBindsTheState() throws Exception {
        RecordingRunner runner = new RecordingRunner();

        assertEquals(3, new JcrHeldQueries(runner).count("siteA", null, Set.of("held")));

        assertEquals(Map.of("state0", "held"), runner.values.get(0));
    }

    private static final Instant LIMIT = Instant.parse("2026-10-20T12:00:00Z");
    private static final String FINISHED = "SELECT * FROM [" + QuarantineTree.HELD_TYPE + "] AS held"
            + " WHERE ISDESCENDANTNODE(held, '/sites/siteA/formidable-quarantine')"
            + " AND held.[" + QuarantineTree.FORM_ID + "] = $form"
            + " AND (held.[" + QuarantineTree.STATE + "] = $state0 OR held.[" + QuarantineTree.STATE + "] = $state1)"
            + " AND held.[" + QuarantineTree.CREATED_AT + "] < $now"
            + " ORDER BY held.[" + QuarantineTree.CREATED_AT + "] ASC";

    @Test
    void theFinishedQueryBindsTheFormTheTwoFinalStatesTheTimeOfIntakeAndThePage() throws Exception {
        RecordingRunner runner = new RecordingRunner();

        new JcrHeldQueries(runner).finished("siteA", FORM, LIMIT, 1000, 500);

        assertEquals(List.of(FINISHED), runner.statements);
        assertEquals(List.of(Map.of("form", FORM, "state0", HeldStates.COMPLETED, "state1", HeldStates.REJECTED)),
                runner.values);
        assertEquals(List.of(LIMIT), runner.times);
        assertEquals(List.of(List.of(1000, 500)), runner.pages.stream().map(page -> List.of(page[0], page[1])).toList());
    }

    @Test
    void aFinishedQueryThatTheRepositoryRefusesIsAnErrorOfTheStoreWithItsCause() {
        RepositoryException refused = new RepositoryException("the index cannot be read");
        JcrHeldQueries queries = new JcrHeldQueries(new RecordingRunner() {
            @Override
            public List<HeldRecord> records(String statement, Map<String, String> bound, Instant now, int offset,
                                            int limit) throws RepositoryException {
                throw refused;
            }
        });

        QuarantineStoreException error = assertThrows(QuarantineStoreException.class,
                () -> queries.finished("siteA", FORM, LIMIT, 0, 500));
        assertSame(refused, error.getCause());
    }

    /** Jahia accepts a site key of any length, and the characters that its configuration adds. */
    @Test
    void theFinishedQueryOfASiteKeyThatJahiaAcceptsNamesItsRootWithTheQuotesDoubled() throws Exception {
        Map<String, String> roots = Map.of("a".repeat(70), "a".repeat(70), "site.a", "site.a", "o'site", "o''site",
                "a') OR (1=1", "a'') OR (1=1");
        for (Map.Entry<String, String> key : roots.entrySet()) {
            RecordingRunner runner = new RecordingRunner();

            new JcrHeldQueries(runner).finished(key.getKey(), FORM, LIMIT, 0, 500);

            assertEquals(List.of(FINISHED.replace("/sites/siteA/", "/sites/" + key.getValue() + "/")),
                    runner.statements, key.getKey());
        }
    }
}
