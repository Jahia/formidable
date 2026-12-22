package org.jahia.modules.formidable.quarantine.store;

import org.junit.jupiter.api.Test;

import javax.jcr.RepositoryException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
        /** The limit of each statement of {@code records}. */
        final List<Integer> limits = new ArrayList<>();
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
            limits.add(limit);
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

    /** Jahia accepts a site key of any length, and the characters that its configuration adds. */
    @Test
    void theDueQueriesOfASiteKeyThatJahiaAcceptsNameItsRootWithTheQuotesDoubled() throws Exception {
        Map<String, String> roots = Map.of("a".repeat(70), "a".repeat(70), "site.a", "site.a", "o'site", "o''site",
                "a') OR (1=1", "a'') OR (1=1");
        for (Map.Entry<String, String> key : roots.entrySet()) {
            RecordingRunner runner = new RecordingRunner();

            new JcrHeldQueries(runner).due(key.getKey(), null, NOW, false, 500);

            assertEquals(3, runner.statements.size(), key.getKey());
            for (String statement : runner.statements) {
                assertTrue(statement.startsWith("SELECT * FROM [" + QuarantineTree.HELD_TYPE + "] AS held WHERE"
                        + " ISDESCENDANTNODE(held, '/sites/" + key.getValue() + "/formidable-quarantine') AND ("),
                        statement);
            }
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

    private static final Instant NOW = Instant.parse("2026-11-19T12:00:00Z");
    private static final String OTHER_FORM = "6a1f0c3e-0000-4000-8000-000000000002";
    private static final String SELECT = "SELECT * FROM [" + QuarantineTree.HELD_TYPE + "] AS held"
            + " WHERE ISDESCENDANTNODE(held, '/sites/siteA/formidable-quarantine')";
    private static final String BY_FORM = " AND held.[" + QuarantineTree.FORM_ID + "] = $form";
    private static final String OLDEST_FIRST = " ORDER BY held.[" + QuarantineTree.CREATED_AT + "] ASC";
    private static final String BY_NEXT_ATTEMPT = " ORDER BY held.[" + QuarantineTree.NEXT_ATTEMPT + "] ASC, held.["
            + QuarantineTree.CREATED_AT + "] ASC";
    /** The order of a pass: no next attempt first, oldest first, then the next attempt that comes first. */
    private static final Comparator<HeldRecord> PASS_ORDER = Comparator
            .comparing(HeldRecord::nextAttempt, Comparator.nullsFirst(Comparator.<Instant>naturalOrder()))
            .thenComparing(HeldRecord::createdAt);
    private static final Pattern STATES = Pattern.compile("^ AND \\(held\\.\\[" + QuarantineTree.STATE
            + "] = \\$(state\\d)(?: OR held\\.\\[" + QuarantineTree.STATE + "] = \\$(state\\d))?\\)");

    /**
     * A repository that answers each statement of {@code records} by its clauses, over the records it stores, as its
     * index would. A clause that it does not know fails the test, and so does a time bound to a statement that names
     * no {@code $now}, which the repository refuses.
     */
    private static final class IndexRunner extends RecordingRunner {
        final List<HeldRecord> stored = new ArrayList<>();

        @Override
        public List<HeldRecord> records(String statement, Map<String, String> bound, Instant now, int offset,
                                            int limit) throws RepositoryException {
            super.records(statement, bound, now, offset, limit);
            boolean byNextAttempt = statement.endsWith(BY_NEXT_ATTEMPT);
            assertTrue(statement.startsWith(SELECT) && (byNextAttempt || statement.endsWith(OLDEST_FIRST)), statement);
            String clauses = statement.substring(SELECT.length(),
                    statement.length() - (byNextAttempt ? BY_NEXT_ATTEMPT : OLDEST_FIRST).length());
            List<Predicate<HeldRecord>> conditions = new ArrayList<>();
            if (clauses.startsWith(BY_FORM)) {
                conditions.add(held -> bound.get("form").equals(held.formId()));
                clauses = clauses.substring(BY_FORM.length());
            }
            Matcher states = STATES.matcher(clauses);
            assertTrue(states.find(), statement);
            Set<String> in = new HashSet<>(Arrays.asList(bound.get(states.group(1)), bound.get(states.group(2))));
            conditions.add(held -> in.contains(held.state()));
            clauses = clauses.substring(states.end());
            if (clauses.equals(JcrHeldQueries.ATTEMPT_CAME)) {
                assertNotNull(now, statement);
                conditions.add(held -> held.nextAttempt() != null && !held.nextAttempt().isAfter(now));
            } else {
                assertNull(now, statement);
                if (clauses.equals(JcrHeldQueries.NO_ATTEMPT)) {
                    conditions.add(held -> held.nextAttempt() == null);
                } else if (clauses.equals(JcrHeldQueries.ANY_ATTEMPT)) {
                    conditions.add(held -> held.nextAttempt() != null);
                } else {
                    assertEquals("", clauses, "a clause that the index does not answer");
                }
            }
            Comparator<HeldRecord> order = byNextAttempt
                    ? Comparator.comparing(HeldRecord::nextAttempt).thenComparing(HeldRecord::createdAt)
                    : Comparator.comparing(HeldRecord::createdAt);
            return stored.stream().filter(held -> conditions.stream().allMatch(test -> test.test(held)))
                    .sorted(order).limit(limit).toList();
        }
    }

    /** The rule of a due submission that the architecture page states, written out for the test. */
    private static boolean takenByAPass(HeldRecord held, String formId, boolean ignoreSchedule) {
        boolean taken = HeldStates.HELD.equals(held.state()) || HeldStates.CHECKING.equals(held.state());
        boolean ofForm = formId == null || formId.equals(held.formId());
        boolean scheduled = ignoreSchedule || held.nextAttempt() == null || !held.nextAttempt().isAfter(NOW);
        return taken && ofForm && scheduled;
    }

    @Test
    void theDueQueriesSelectExactlyTheSubmissionsThatAPassTakesOnceEachInTheOrderOfAPass() throws Exception {
        IndexRunner runner = new IndexRunner();
        int index = 0;
        for (String form : List.of(FORM, OTHER_FORM)) {
            for (String state : HeldStates.ALL) {
                for (Instant next : Arrays.asList(null, NOW.minusSeconds(60), NOW, NOW.plusSeconds(60))) {
                    // each record older than the one before: the order of a query is not the order of the store
                    runner.stored.add(new HeldRecord("/sites/siteA/formidable-quarantine/" + form + "/held-" + index,
                            form, "siteA", state, NOW.minusSeconds(index), 1, next, 0, List.of(), List.of(), true,
                            List.of(), null));
                    index++;
                }
            }
        }
        JcrHeldQueries queries = new JcrHeldQueries(runner);

        for (String formId : Arrays.asList(FORM, null)) {
            for (boolean ignoreSchedule : List.of(false, true)) {
                List<HeldRecord> expected = runner.stored.stream()
                        .filter(held -> takenByAPass(held, formId, ignoreSchedule))
                        .sorted(PASS_ORDER).toList();

                String asked = "form " + formId + ", schedule ignored " + ignoreSchedule;

                List<HeldRecord> due = queries.due("siteA", formId, NOW, ignoreSchedule, 1000);
                List<HeldRecord> capped = queries.due("siteA", formId, NOW, ignoreSchedule, 3);

                assertEquals(expected, due, asked);
                assertEquals(expected.subList(0, 3), capped, "the three oldest, " + asked);
            }
        }
    }

    @Test
    void aScheduledPassRunsThreeQueriesThatKeepTheirNotOutOfAnyOrAndBindTheTimeOnce() throws Exception {
        RecordingRunner runner = new RecordingRunner();

        new JcrHeldQueries(runner).due("siteA", FORM, NOW, false, 500);

        String states = " AND (held.[state] = $state0 OR held.[state] = $state1)";
        String noAttempt = SELECT + BY_FORM + " AND (held.[state] = $state0)"
                + " AND NOT held.[nextAttempt] IS NOT NULL" + OLDEST_FIRST;
        assertEquals(List.of(SELECT + BY_FORM + states + " AND held.[nextAttempt] <= $now" + BY_NEXT_ATTEMPT, noAttempt,
                noAttempt), runner.statements);
        assertEquals(List.of(Map.of("form", FORM, "state0", HeldStates.CHECKING, "state1", HeldStates.HELD),
                Map.of("form", FORM, "state0", HeldStates.CHECKING), Map.of("form", FORM, "state0", HeldStates.HELD)),
                runner.values);
        assertEquals(Arrays.asList(NOW, null, null), runner.times);
        assertEquals(List.of(500, 500, 500), runner.limits, "each query reads the cap at most");
    }

    @Test
    void aPassThatIgnoresTheScheduleTakesAnyNextAttemptInTheOrderOfTheNextAttempt() throws Exception {
        RecordingRunner runner = new RecordingRunner();

        new JcrHeldQueries(runner).due("siteA", null, NOW, true, 500);

        String noAttempt = SELECT + " AND (held.[state] = $state0) AND NOT held.[nextAttempt] IS NOT NULL"
                + OLDEST_FIRST;
        assertEquals(List.of(SELECT + " AND (held.[state] = $state0 OR held.[state] = $state1)"
                + " AND held.[nextAttempt] IS NOT NULL" + BY_NEXT_ATTEMPT, noAttempt, noAttempt), runner.statements);
        assertEquals(Arrays.asList(null, null, null), runner.times, "no time to compare to");
    }

    @Test
    void aRecordThatTwoQueriesReturnComesBackOnce() throws Exception {
        HeldRecord twice = heldOf("siteA");
        RecordingRunner runner = new RecordingRunner();
        runner.found = List.of(twice);

        assertEquals(List.of(twice), new JcrHeldQueries(runner).due("siteA", null, NOW, false, 500));
        assertEquals(3, runner.statements.size(), "the three queries each returned it");
    }

    @Test
    void aQueryThatTheRepositoryRefusesIsAnErrorOfTheStoreWithItsCause() {
        RepositoryException refused = new RepositoryException("the index cannot be read");
        JcrHeldQueries queries = new JcrHeldQueries(new RecordingRunner() {
            @Override
            public List<HeldRecord> records(String statement, Map<String, String> bound, Instant now, int offset,
                                            int limit) throws RepositoryException {
                throw refused;
            }
        });

        QuarantineStoreException failed = assertThrows(QuarantineStoreException.class,
                () -> queries.due("siteA", null, NOW, false, 500));

        assertSame(refused, failed.getCause());
    }
}
