package org.jahia.modules.formidable.quarantine.graphql;

import graphql.GraphQLContext;
import org.jahia.modules.formidable.quarantine.chain.CheckTrace;
import org.jahia.modules.formidable.quarantine.files.FileAccess;
import org.jahia.modules.formidable.quarantine.files.FileAccessSource;
import org.jahia.modules.formidable.quarantine.ops.InMemoryOperations;
import org.jahia.modules.formidable.quarantine.ops.Managers;
import org.jahia.modules.formidable.quarantine.ops.Operation;
import org.jahia.modules.formidable.quarantine.ops.OperationRefusedException;
import org.jahia.modules.formidable.quarantine.ops.OperationResult;
import org.jahia.modules.formidable.quarantine.ops.QuarantineOperations;
import org.jahia.modules.formidable.quarantine.ops.QuarantineRetention;
import org.jahia.modules.formidable.quarantine.run.FakeRunLock;
import org.jahia.modules.formidable.quarantine.run.InMemoryQuarantine;
import org.jahia.modules.formidable.quarantine.run.InMemoryQuarantine.Held;
import org.jahia.modules.formidable.quarantine.run.SiteLocks;
import org.jahia.modules.formidable.quarantine.state.HeldState;
import org.jahia.modules.formidable.quarantine.store.AuditRecord;
import org.jahia.modules.formidable.quarantine.store.CheckStore;
import org.jahia.modules.formidable.quarantine.store.DecisionRecord;
import org.jahia.modules.formidable.quarantine.store.HeldIds;
import org.jahia.modules.formidable.quarantine.store.HeldQueries;
import org.jahia.modules.formidable.quarantine.store.HeldRecord;
import org.jahia.modules.formidable.quarantine.store.OutcomeRecord;
import org.jahia.modules.formidable.quarantine.store.Sha256;
import org.jahia.modules.formidable.quarantine.store.QuarantineSites;
import org.jahia.modules.formidable.quarantine.store.QuarantineStore;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.jahia.modules.graphql.provider.dxm.BaseGqlClientException;
import org.jahia.modules.graphql.provider.dxm.DataFetchingException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.invocation.Invocation;
import org.slf4j.Logger;

import javax.jcr.RepositoryException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/**
 * The GraphQL API of the quarantine over the stores in memory: the permission on the site before any read, the scope
 * of the site, the page and its limit, the values a form shows, the allowed operations, the operations and the purge,
 * the records read once per request, and the errors and log lines that never quote a value.
 */
class SiteQuarantineTest {

    private static final String SITE = InMemoryQuarantine.SITE;
    private static final String FORM = "6a1f0c3e-0000-4000-8000-000000000001";
    private static final String OTHER_FORM = "6a1f0c3e-0000-4000-8000-000000000002";
    private static final String SHA = "0".repeat(64);
    private static final Instant NOW = Instant.parse("2026-11-19T12:00:00Z");
    /** The message of a failure that quotes a value, which no log line and no answer may repeat. */
    private static final String VALUE_MESSAGE = "the property fullName of Ada";
    private static final String FORM_IDS = "formIds";

    /** A double of {@link Managers}: who the user is, and the sites the user manages. */
    private static class FakeManagers implements Managers {
        boolean administrator;
        boolean fileAccess;
        int fileChecks;
        final List<String> managedSites = new ArrayList<>(List.of(SITE));

        @Override
        public String currentUserName() {
            return "quarManager";
        }

        @Override
        public boolean isServerAdministrator() {
            return administrator;
        }

        @Override
        public boolean mayManage(String siteKey) {
            return administrator || managedSites.contains(siteKey);
        }

        @Override
        public boolean mayAccessFiles(String siteKey) {
            fileChecks++;
            return mayManage(siteKey) && fileAccess;
        }
    }

    private InMemoryQuarantine stores;
    private FakeManagers managers;
    private FormFacts facts;
    private final List<String> operated = new ArrayList<>();
    private Exception refusal;
    private final List<String> formsRead = new ArrayList<>();
    /** Each call of the store and of the queries: the method and its arguments. */
    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    private Logger log;
    private final FakeRunLock runLock = new FakeRunLock();
    private final SiteLocks siteLocks = new SiteLocks();

    @BeforeEach
    void setUp() {
        stores = new InMemoryQuarantine();
        managers = new FakeManagers();
        facts = new FormFacts("Claims", false, Map.of("remoteCheck", "fmdbquar:remoteStubCheck"));
        log = mock(Logger.class);
        // the warnings are guarded: a log that writes them, as the default configuration does
        when(log.isWarnEnabled()).thenReturn(true);
    }

    /** A double that records each call, then hands it to the stores in memory. */
    @SuppressWarnings("unchecked")
    private <T> T recording(Class<T> type) {
        return (T) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            calls.add(method.getName() + " " + Arrays.toString(args));
            try {
                return method.invoke(stores, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    private SiteQuarantine site() {
        return new SiteQuarantine(SITE, new SiteQuarantine.Services(recording(QuarantineStore.class), stores,
                recording(HeldQueries.class), this::operate, this::purge, managers, (siteKey, formId) -> {
            formsRead.add(formId);
            return facts;
        }), log);
    }

    private OperationResult operate(String path, Operation operation)
            throws OperationRefusedException, QuarantineStoreException {
        operated.add(operation.value() + " " + path);
        if (refusal instanceof OperationRefusedException refused) {
            throw refused;
        }
        if (refusal instanceof QuarantineStoreException failed) {
            throw failed;
        }
        if (refusal instanceof RuntimeException failed) {
            throw failed;
        }
        Held held = stores.held.get(path);
        held.state = HeldState.REJECTED.value();
        held.audit.add(new AuditRecord(operation.value(), "quarManager", "needsReview", "rejected", NOW));
        return new OperationResult(path, operation, HeldState.NEEDS_REVIEW, HeldState.REJECTED);
    }

    private QuarantineRetention.Report purge(String siteKey, Integer olderThanDays) {
        List<String> purged = new ArrayList<>();
        for (Held held : List.copyOf(stores.held.values())) {
            if (HeldState.REJECTED.value().equals(held.state)) {
                purged.add(held.path);
                stores.held.remove(held.path);
            }
        }
        return olderThanDays == null
                ? new QuarantineRetention.Report(30, QuarantineRetention.Limit.PLATFORM, purged, List.of(), List.of())
                : new QuarantineRetention.Report(olderThanDays, QuarantineRetention.Limit.CALL, purged, List.of(),
                        List.of());
    }

    private Held inState(String formId, HeldState state) {
        Held held = stores.hold(formId, "INCONCLUSIVE\nA note");
        held.state = state.value();
        return held;
    }

    private static String idOf(Held held) {
        return HeldIds.idOf(SITE, held.path);
    }

    /** Every argument of every call of the log, varargs flattened: what a log line would print. */
    private List<Object> loggedArguments() {
        List<Object> logged = new ArrayList<>();
        for (Invocation invocation : mockingDetails(log).getInvocations()) {
            for (Object argument : invocation.getArguments()) {
                if (argument instanceof Object[] many) {
                    logged.addAll(Arrays.asList(many));
                } else {
                    logged.add(argument);
                }
            }
        }
        return logged;
    }

    private List<String> callsOf(String method) {
        return calls.stream().filter(call -> call.startsWith(method + " ")).toList();
    }

    @Test
    void theApiOpensTheQuarantineOfASiteToItsManagersAlone() {
        ManagerApi api = new ManagerApi(managers, (siteKey, formId) -> facts);
        api.setStore(stores);
        api.setCheckStore(stores);
        api.setQueries(stores);
        api.setOperations(new QuarantineOperations());
        api.setRetention(new QuarantineRetention());

        assertNotNull(api.open(SITE), "a manager of the site");
        assertNull(api.open("otherSite"), "a site the user does not manage");
        managers.managedSites.add("../" + SITE);
        managers.managedSites.add("a/b");
        assertNull(api.open("../" + SITE), "a key with a path separator");
        assertNull(api.open("a/b"), "a key with a path separator");
        assertNull(api.open(null), "no key");
        managers.managedSites.clear();
        assertNull(api.open(SITE), "a user who manages no site");
    }

    /** The API with its services, for the user that the managers answer for. */
    private ManagerApi api(Managers users) {
        ManagerApi api = new ManagerApi(users, (key, formId) -> facts);
        api.setStore(stores);
        api.setCheckStore(stores);
        api.setQueries(stores);
        api.setOperations(new QuarantineOperations());
        api.setRetention(new QuarantineRetention());
        return api;
    }

    /** The run holds and checks the submissions of every site whose key names a node: its managers open them too. */
    @ParameterizedTest
    @MethodSource("keysThatNameANode")
    void theApiOpensASiteWhoseKeyNamesANodeToItsManagers(String siteKey) {
        ManagerApi api = api(managers);
        managers.managedSites.add(siteKey);

        assertNotNull(api.open(siteKey), siteKey);
        assertNotNull(api.open(siteKey, GraphQLContext.newContext().build()), siteKey);
    }

    /** A dot, a quote, a space, more than 64 characters. */
    static Stream<String> keysThatNameANode() {
        return Stream.of("site.a", "o'site", "with space", "a".repeat(70));
    }

    @Test
    void theApiAsksNoPermissionForAKeyThatNamesNoNode() {
        List<String> asked = new ArrayList<>();
        Managers recording = new FakeManagers() {
            @Override
            public boolean mayManage(String siteKey) {
                asked.add(siteKey);
                return true;
            }
        };
        ManagerApi api = api(recording);

        assertNull(api.open(".."));
        assertNull(api.open(""));
        assertNull(api.open("a/b"));
        assertNull(api.open("a:b"));
        assertNull(api.open("a\u0001"));
        assertNull(api.open("x\r\nforged"));
        assertNull(api.open(" a"));
        assertNull(api.open("{}siteB"));
        assertNull(api.open(null, GraphQLContext.newContext().build()));
        assertEquals(List.of(), asked);
    }

    @Test
    void aFailureOfThePermissionCheckAnswersTheFixedMessage() {
        Managers failing = new FakeManagers() {
            @Override
            public boolean mayManage(String siteKey) {
                throw new IllegalStateException("the property secretName is missing");
            }
        };
        ManagerApi api = new ManagerApi(failing, (siteKey, formId) -> facts);

        DataFetchingException error = assertThrows(DataFetchingException.class, () -> api.open(SITE));

        assertEquals(SiteQuarantine.READ_FAILED, error.getMessage());
    }

    @Test
    void theCountsListEveryStateOfTheSite() {
        inState(FORM, HeldState.NEEDS_REVIEW);
        inState(FORM, HeldState.NEEDS_REVIEW);
        inState(OTHER_FORM, HeldState.COMPLETED);

        List<GqlStateCount> counts = site().counts();

        assertEquals(GqlState.values().length, counts.size(), "every state listed");
        for (GqlStateCount count : counts) {
            int expected = switch (count.getState()) {
                case NEEDS_REVIEW -> 2;
                case COMPLETED -> 1;
                default -> 0;
            };
            assertEquals(expected, count.getCount(), count.getState().name());
        }
        assertEquals(GqlState.values().length, callsOf("count").size(), "one query per state");
    }

    /** 1+4: aliases of the quarantine of a site, and of its counts and totals, run each count query once. */
    @Test
    void theAliasesOfARequestRunEachCountQueryOnce() {
        inState(FORM, HeldState.NEEDS_REVIEW);
        ManagerApi api = new ManagerApi(managers, (siteKey, formId) -> facts);
        api.setStore(stores);
        api.setCheckStore(stores);
        api.setQueries(recording(HeldQueries.class));
        api.setOperations(new QuarantineOperations());
        api.setRetention(new QuarantineRetention());
        GraphQLContext request = GraphQLContext.newContext().build();

        api.open(SITE, request).counts();
        api.open(SITE, request).counts();
        api.open(SITE, request).page(FORM, null, 0, 25, null);
        api.open(SITE, request).page(FORM, null, 0, 25, null);

        assertEquals(GqlState.values().length + 1, callsOf("count").size(), callsOf("count").toString());
        assertEquals(2, callsOf("page").size(), "the page itself is read for each alias");
        assertEquals(GqlState.values().length * 2 + 1,
                countsOfAnotherRequest(api), "another request counts again");
    }

    private int countsOfAnotherRequest(ManagerApi api) {
        api.open(SITE, GraphQLContext.newContext().build()).counts();
        return callsOf("count").size();
    }

    @Test
    void theFormsAreThoseWithHeldSubmissionsByTitleWithTheirCount() {
        inState(FORM, HeldState.NEEDS_REVIEW);
        inState(FORM, HeldState.COMPLETED);
        inState(OTHER_FORM, HeldState.HELD);
        stores.emptyForms.add("6a1f0c3e-0000-4000-8000-000000000003");
        stores.emptyForms.add("not-a-form");
        Map<String, FormFacts> titles = Map.of(FORM, new FormFacts("Zeta claims", false, Map.of()),
                OTHER_FORM, new FormFacts("alpha contact", false, Map.of()));
        SiteQuarantine site = new SiteQuarantine(SITE, new SiteQuarantine.Services(stores, stores,
                recording(HeldQueries.class), this::operate, this::purge, managers,
                (siteKey, formId) -> titles.getOrDefault(formId, FormFacts.NONE)), log);

        List<GqlForm> forms = site.forms();

        assertEquals(List.of(OTHER_FORM, FORM), forms.stream().map(GqlForm::getFormId).toList(), "by title");
        assertEquals(List.of(1, 2), forms.stream().map(GqlForm::getCount).toList());
        assertEquals("alpha contact", forms.get(0).getFormTitle());
        assertEquals(1, callsOf(FORM_IDS).size());
        assertFalse(callsOf("count").toString().contains("not-a-form"), "no query for a folder that is not a form");
    }

    /** The forms of a request are listed once, whatever the aliases, and listed again after an operation. */
    @Test
    void theFormsAreListedOncePerRequestAndAgainAfterAnOperation() {
        String id = idOf(inState(FORM, HeldState.NEEDS_REVIEW));
        SiteQuarantine site = site();

        site.forms();
        site.forms();
        assertEquals(1, callsOf(FORM_IDS).size(), "aliases");
        assertEquals(1, callsOf("count").size(), "one count per form");

        site.operate(id, GqlOperation.REJECT);
        assertEquals(1, site.forms().get(0).getCount());
        assertEquals(2, callsOf(FORM_IDS).size(), "listed again after the operation");
    }

    @Test
    void anOperationCountsAgain() {
        String id = idOf(inState(FORM, HeldState.NEEDS_REVIEW));
        SiteQuarantine site = site();
        site.counts();

        site.operate(id, GqlOperation.REJECT);
        List<GqlStateCount> after = site.counts();

        assertEquals(GqlState.values().length * 2, callsOf("count").size());
        assertEquals(1, after.stream().filter(count -> count.getState() == GqlState.REJECTED).findFirst()
                .orElseThrow().getCount());
    }

    @Test
    void aPageKeepsTheStatesAskedForOldestFirst() {
        Held first = inState(FORM, HeldState.NEEDS_REVIEW);
        inState(FORM, HeldState.COMPLETED);
        Held third = inState(OTHER_FORM, HeldState.NEEDS_REVIEW);

        GqlSubmissionPage page = site().page(null, List.of(GqlState.NEEDS_REVIEW, GqlState.NEEDS_REVIEW), 0, 25, null);

        assertEquals(2, page.getTotalCount());
        assertEquals(List.of(idOf(first), idOf(third)), page.getItems().stream().map(GqlHeldSubmission::getId).toList());
        assertEquals(List.of(idOf(first)),
                site().page(FORM, List.of(GqlState.NEEDS_REVIEW), null, null, null).getItems().stream()
                        .map(GqlHeldSubmission::getId).toList(), "one form");
    }

    @Test
    void aPageListsTheNewestFirstWhenAsked() {
        Held first = inState(FORM, HeldState.NEEDS_REVIEW);
        Held second = inState(FORM, HeldState.NEEDS_REVIEW);

        assertEquals(List.of(idOf(second), idOf(first)), site().page(FORM, null, 0, 25, true).getItems().stream()
                .map(GqlHeldSubmission::getId).toList());
        assertEquals(List.of(idOf(first), idOf(second)), site().page(FORM, null, 0, 25, null).getItems().stream()
                .map(GqlHeldSubmission::getId).toList(), "the oldest first by default");
        assertTrue(callsOf("page").get(0).endsWith(", 0, 25, true]"), callsOf("page").toString());
    }

    @Test
    void aPageHoldsAtMostOneHundredItemsAndANegativeOffsetStartsAtTheFirst() {
        for (int i = 0; i < 105; i++) {
            inState(FORM, HeldState.NEEDS_REVIEW);
        }

        GqlSubmissionPage page = site().page(FORM, null, -3, 1000, null);

        assertEquals(105, page.getTotalCount());
        assertEquals(SiteQuarantine.MAX_LIMIT, page.getLimit());
        assertEquals(SiteQuarantine.MAX_LIMIT, page.getItems().size());
        assertEquals(0, page.getOffset());
        assertTrue(callsOf("page").get(0).endsWith(", 0, 100, false]"), callsOf("page").toString());
        assertEquals(5, site().page(FORM, List.of(), 100, 100, null).getItems().size(), "the last page");
        assertEquals(SiteQuarantine.DEFAULT_LIMIT, site().page(FORM, null, null, null, null).getItems().size());
    }

    @Test
    void aListOfStatesLongerThanTheStatesIsRefused() {
        List<GqlState> states = new ArrayList<>(List.of(GqlState.values()));
        states.add(GqlState.HELD);

        SiteQuarantine site = site();
        DataFetchingException error = assertThrows(DataFetchingException.class, () -> site.page(null, states, 0, 25, null));

        assertEquals(SiteQuarantine.TOO_MANY_STATES, error.getMessage());
        assertTrue(calls.isEmpty(), "no query");
    }

    /** f2: the guard of the form, not the double, keeps the query from running. */
    @Test
    void aFormIdentifierThatIsNotOneQueriesNothing() {
        inState(FORM, HeldState.NEEDS_REVIEW);

        GqlSubmissionPage page = site().page("../" + FORM, null, 0, 25, null);

        assertEquals(0, page.getTotalCount());
        assertTrue(page.getItems().isEmpty());
        assertTrue(calls.isEmpty(), calls.toString());
    }

    /** f3: the guard of the identifier, not the double, keeps the store from reading another path. */
    @Test
    void aSubmissionIsReadBelowTheRootOfTheSiteOnly() {
        Held held = inState(FORM, HeldState.NEEDS_REVIEW);

        assertEquals(idOf(held), site().submission(idOf(held)).getId());
        assertEquals(1, callsOf("heldRecord").size());
        assertNull(site().submission(FORM + "/2026/11/19/held-00000000-0000-4000-8000-999999999999"), "unknown");
        calls.clear();
        assertNull(site().submission("../../otherSite/formidable-quarantine/" + idOf(held)), "relative segment");
        assertNull(site().submission(held.path), "an absolute path");
        assertNull(site().submission(idOf(held) + "/item0"), "a node below the submission");
        assertNull(site().submission(null), "no identifier");
        assertTrue(calls.isEmpty(), calls.toString());
    }

    /**
     * f24: a record that names another site than its path is not opened. JcrHeldQueriesTest proves that a page leaves
     * it out: the query, not this class, filters the page.
     */
    @Test
    void aRecordThatNamesAnotherSiteIsNotOpened() {
        Held held = inState(FORM, HeldState.NEEDS_REVIEW);
        held.siteKey = "otherSite";
        Held none = inState(FORM, HeldState.NEEDS_REVIEW);
        none.siteKey = null;

        assertNull(site().submission(idOf(held)), "opened");
        assertNull(site().submission(idOf(none)), "opened with no site");
    }

    @Test
    void theFilesCarryTheOutcomesOfTheirChecksWithTheTypeOfEachCheck() {
        Held held = stores.hold(FORM, "VERDICT:PASS\nOne", "VERDICT:FAIL\nTwo");
        held.outcomes.put("item0/remoteCheck", new OutcomeRecord("item0", "remoteCheck", SHA, OutcomeRecord.PASS,
                "stub.marker", false, null, 0, NOW, "no threat found"));
        held.outcomes.put("item1/goneCheck", new OutcomeRecord("item1", "goneCheck", SHA, OutcomeRecord.PENDING,
                null, false, "a-ticket", 0, NOW));

        List<GqlFile> files = site().submission(idOf(held)).getFiles();

        assertEquals(List.of("item0", "item1"), files.stream().map(GqlFile::getItem).toList());
        GqlCheckOutcome passed = files.get(0).getChecks().get(0);
        assertEquals(List.of("remoteCheck", "fmdbquar:remoteStubCheck", "PASS", "stub.marker"),
                List.of(passed.getName(), passed.getType(), passed.getVerdict(), passed.getReasonCode()));
        assertEquals("no threat found", passed.getDetail(), "the detail the check gave");
        GqlCheckOutcome pending = files.get(1).getChecks().get(0);
        assertNull(pending.getType(), "a check the form no longer lists");
        assertNull(pending.getDetail(), "an outcome with no detail");
        assertTrue(pending.isTicketPending(), "a ticket is pending, and never answered");
    }

    @Test
    void theFilesListEveryCheckOfTheListInItsOrderWithWhyACheckHasNoOutcome() {
        Held held = stores.hold(FORM, "VERDICT:FAIL\nOne");
        held.outcomes.put("item0/remoteCheck", new OutcomeRecord("item0", "remoteCheck", SHA, OutcomeRecord.FAIL,
                "allowList.extensionRefused", false, null, 0, NOW));
        held.outcomes.put("item0/goneCheck", new OutcomeRecord("item0", "goneCheck", SHA, OutcomeRecord.PASS,
                null, false, null, 0, NOW));
        SiteQuarantine site = site().withTracer((heldRecord, outcomes) -> Map.of("item0", List.of(new CheckTrace.Traced("virusScan", CheckTrace.Status.NOT_APPLICABLE),
                    new CheckTrace.Traced("remoteCheck", CheckTrace.Status.RECORDED),
                    new CheckTrace.Traced("lastCheck", CheckTrace.Status.AFTER_STOP))));

        GqlFile file = site.submission(idOf(held)).getFiles().get(0);
        List<GqlCheckOutcome> checks = file.getChecks();

        assertEquals(List.of("virusScan", "remoteCheck", "lastCheck", "goneCheck"),
                checks.stream().map(GqlCheckOutcome::getName).toList(), "the list, then a check it no longer holds");
        assertEquals(List.of(GqlCheckStatus.NOT_APPLICABLE, GqlCheckStatus.RECORDED, GqlCheckStatus.AFTER_STOP,
                GqlCheckStatus.RECORDED), checks.stream().map(GqlCheckOutcome::getStatus).toList());
        assertNull(checks.get(0).getVerdict(), "no outcome, no verdict");
        assertNull(checks.get(0).getSha256());
        assertEquals("FAIL", checks.get(1).getVerdict());
        assertTrue(file.isChecksListed(), "the list of the form was read");
    }

    @Test
    void theChecksAreTracedOnceAndOnlyWhenAFieldReadsThem() {
        Held held = stores.hold(FORM, "VERDICT:PASS\nOne", "VERDICT:PASS\nTwo");
        List<String> traced = new ArrayList<>();
        SiteQuarantine site = site().withTracer((heldRecord, outcomes) -> {
            traced.add(heldRecord.path());
            return Map.of("item0", List.of(new CheckTrace.Traced("virusScan", CheckTrace.Status.WAITING)),
                    "item1", List.of(new CheckTrace.Traced("virusScan", CheckTrace.Status.WAITING)));
        });

        List<GqlFile> files = site.submission(idOf(held)).getFiles();
        files.forEach(GqlFile::getName);
        assertEquals(List.of(), traced, "a list of submissions reads no check");

        files.forEach(GqlFile::getChecks);
        files.forEach(GqlFile::isChecksListed);
        assertEquals(List.of(held.path), traced, "one trace for the files of the submission");
    }

    @Test
    void aFileReadsTheOutcomeThatItSharesBeforeItsOwnRecordIsWritten() {
        Held held = stores.hold(FORM, "VERDICT:PASS\nSame", "VERDICT:PASS\nSame");
        String sha = Sha256.hex("VERDICT:PASS\nSame".getBytes(StandardCharsets.UTF_8));
        held.outcomes.put("item0/remoteCheck", new OutcomeRecord("item0", "remoteCheck", sha, OutcomeRecord.FAIL,
                "MALWARE", false, null, 1, NOW));
        SiteQuarantine site = site().withTracer((heldRecord, outcomes) -> Map.of(
                "item0", List.of(new CheckTrace.Traced("remoteCheck", CheckTrace.Status.RECORDED)),
                "item1", List.of(new CheckTrace.Traced("remoteCheck", CheckTrace.Status.RECORDED))));

        GqlCheckOutcome second = site.submission(idOf(held)).getFiles().get(1).getChecks().get(0);

        assertEquals(GqlCheckStatus.RECORDED, second.getStatus());
        assertEquals(OutcomeRecord.FAIL, second.getVerdict(), "the outcome of the same content");
        assertEquals(sha, second.getSha256());
    }

    @Test
    void aFileReadsTheSharedOutcomeOfItsContentAndCheckFromAFileOfItsNameAndTypeFirst() {
        byte[] same = "VERDICT:PASS\nSame".getBytes(StandardCharsets.UTF_8);
        byte[] other = "VERDICT:PASS\nOther".getBytes(StandardCharsets.UTF_8);
        String exe = "application/x-msdownload";
        Held held = stores.hold(FORM);
        stores.addItem(held, "a.txt", "text/plain", same);
        stores.addItem(held, "a.exe", exe, same);
        stores.addItem(held, "a.exe", exe, same);
        stores.addItem(held, "b.exe", exe, other);
        held.outcomes.put("item0/remoteCheck", new OutcomeRecord("item0", "remoteCheck", Sha256.hex(same),
                OutcomeRecord.PASS, null, false, null, 1, NOW));
        held.outcomes.put("item1/remoteCheck", new OutcomeRecord("item1", "remoteCheck", Sha256.hex(same),
                OutcomeRecord.FAIL, "TYPE", false, null, 1, NOW));
        held.outcomes.put("item3/otherCheck", new OutcomeRecord("item3", "otherCheck", Sha256.hex(other),
                OutcomeRecord.PASS, null, false, null, 1, NOW));
        List<CheckTrace.Traced> recorded = List.of(new CheckTrace.Traced("remoteCheck", CheckTrace.Status.RECORDED));
        SiteQuarantine site = site().withTracer((heldRecord, outcomes) ->
                Map.of("item0", recorded, "item1", recorded, "item2", recorded, "item3", recorded));

        List<GqlFile> files = site.submission(idOf(held)).getFiles();

        assertEquals(OutcomeRecord.FAIL, files.get(2).getChecks().get(0).getVerdict(),
                "the outcome of the file of the same name and type");
        GqlCheckOutcome noShare = files.get(3).getChecks().get(0);
        assertEquals(GqlCheckStatus.UNKNOWN, noShare.getStatus(),
                "neither the outcome of another content nor the one of another check");
        List<Object> logged = loggedArguments();
        assertTrue(logged.contains("remoteCheck") && logged.contains("item3"), "the log names the check and the item");
    }

    @Test
    void aRecordedCheckWithNoRecordToShowReadsUnknown() {
        Held held = stores.hold(FORM, "VERDICT:PASS\nOne");
        SiteQuarantine site = site().withTracer((heldRecord, outcomes) -> Map.of(
                "item0", List.of(new CheckTrace.Traced("remoteCheck", CheckTrace.Status.RECORDED))));

        GqlCheckOutcome check = site.submission(idOf(held)).getFiles().get(0).getChecks().get(0);

        assertEquals(GqlCheckStatus.UNKNOWN, check.getStatus());
    }

    @Test
    void aTraceThatFailsLeavesTheRecordedOutcomesAlone() {
        Held held = stores.hold(FORM, "VERDICT:PASS\nOne");
        held.outcomes.put("item0/remoteCheck", new OutcomeRecord("item0", "remoteCheck", SHA, OutcomeRecord.PASS,
                null, false, null, 0, NOW));
        SiteQuarantine site = site().withTracer((heldRecord, outcomes) -> {
            throw new RepositoryException("/sites/acme/secret-path");
        });

        GqlFile file = site.submission(idOf(held)).getFiles().get(0);
        List<GqlCheckOutcome> checks = file.getChecks();

        assertEquals(List.of("remoteCheck"), checks.stream().map(GqlCheckOutcome::getName).toList());
        assertFalse(file.isChecksListed(), "the file says that its checks are the recorded outcomes alone");
        List<Object> logged = loggedArguments();
        assertTrue(logged.contains(RepositoryException.class.getName()), "the class of the failure in the log line");
        assertFalse(logged.toString().contains("secret-path"), "the message of the failure in the log line");
    }

    @Test
    void thePublicValuesAreHiddenUnlessTheFormShowsThem() {
        Held held = inState(FORM, HeldState.NEEDS_REVIEW);

        assertNull(site().submission(idOf(held)).getPublicValues(), "a form that does not show its values");

        facts = new FormFacts("Claims", true, Map.of());
        List<GqlValue> values = site().submission(idOf(held)).getPublicValues();
        assertEquals(List.of("fullName"), values.stream().map(GqlValue::getName).toList());
        assertEquals(List.of("Ada"), values.get(0).getValues());
        assertEquals(List.of("password"), site().submission(idOf(held)).getSensitiveFields(), "the name alone");

        held.valuesPresent = false;
        assertEquals(List.of(), site().submission(idOf(held)).getPublicValues(), "values deleted");
    }

    /** f21: the records of every submission of a page are read in one call, and the form once. */
    @Test
    void theRecordsOfAPageAreReadOnceAndTheFormOnce() {
        for (int i = 0; i < 5; i++) {
            inState(FORM, HeldState.NEEDS_REVIEW);
        }
        facts = new FormFacts("Claims", true, Map.of());
        SiteQuarantine site = site();

        for (GqlHeldSubmission submission : site.page(FORM, null, 0, 25, null).getItems()) {
            submission.getFiles();
            submission.getAudit();
            submission.getDecision();
            submission.getPublicValues();
            submission.getAllowedOperations();
            assertEquals("Claims", submission.getFormTitle());
        }

        assertEquals(1, stores.detailReads, "reads of the records");
        assertEquals(List.of(FORM), formsRead);
    }

    @Test
    void theAllowedOperationsFollowTheStateAndTheDecision() {
        Held review = inState(FORM, HeldState.NEEDS_REVIEW);
        review.decision = new DecisionRecord(DecisionRecord.ACTION_FAILED, null, null, null, 1, NOW);
        Held completed = inState(FORM, HeldState.COMPLETED);

        assertEquals(List.of(GqlOperation.RETRY, GqlOperation.RESUME, GqlOperation.REJECT),
                site().submission(idOf(review)).getAllowedOperations());
        assertEquals("ACTION_FAILED", site().submission(idOf(review)).getReason());
        assertEquals(List.of(), site().submission(idOf(completed)).getAllowedOperations());
    }

    @Test
    void anOperationRunsOnThePathBelowTheRootOfTheSiteAndAnswersTheSubmissionAfterIt() {
        Held held = inState(FORM, HeldState.NEEDS_REVIEW);
        SiteQuarantine site = site();
        assertEquals(List.of(), site.submission(idOf(held)).getAudit(), "audit read before");

        GqlHeldSubmission after = site.operate(idOf(held), GqlOperation.REJECT);

        assertEquals(List.of("reject " + held.path), operated);
        assertEquals(GqlState.REJECTED, after.getState());
        assertEquals(List.of("quarManager"), after.getAudit().stream().map(GqlAuditRecord::getUser).toList());
    }

    @Test
    void anOperationOnAnIdentifierThatIsNotOneRunsNothing() {
        SiteQuarantine site = site();
        BaseGqlClientException error = assertThrows(BaseGqlClientException.class,
                () -> site.operate("../../otherSite/x", GqlOperation.REJECT));

        assertTrue(error.getMessage().contains("No held submission"), error.getMessage());
        assertEquals(Map.of(Refusal.EXTENSION_KEY, "NOT_FOUND"), error.getExtensions());
        assertTrue(operated.isEmpty());
    }

    @Test
    void aRefusedOperationAnswersNotFoundOrTheConflictWithItsCode() {
        String id = idOf(inState(FORM, HeldState.NEEDS_REVIEW));
        SiteQuarantine site = site();

        refusal = new OperationRefusedException(OperationRefusedException.Reason.NOT_FOUND, "secret path detail");
        BaseGqlClientException notFound = assertThrows(BaseGqlClientException.class,
                () -> site.operate(id, GqlOperation.RELEASE));
        assertEquals(String.format(SiteQuarantine.NOT_FOUND, id), notFound.getMessage());
        assertEquals(Map.of(Refusal.EXTENSION_KEY, "NOT_FOUND"), notFound.getExtensions());

        refusal = new OperationRefusedException(OperationRefusedException.Reason.CONFLICT,
                "The operation release is not allowed in state completed");
        BaseGqlClientException conflict = assertThrows(BaseGqlClientException.class,
                () -> site.operate(id, GqlOperation.RELEASE));
        assertTrue(conflict.getMessage().contains("is not allowed in state"), conflict.getMessage());
        assertEquals(Map.of(Refusal.EXTENSION_KEY, "CONFLICT"), conflict.getExtensions());
    }

    /** A failure that is not a refusal carries no code: the client cannot read it as a refusal. */
    @Test
    void aFailedOperationCarriesNoCode() {
        String id = idOf(inState(FORM, HeldState.NEEDS_REVIEW));
        refusal = new QuarantineStoreException("The store is down");
        SiteQuarantine site = site();

        DataFetchingException error = assertThrows(DataFetchingException.class,
                () -> site.operate(id, GqlOperation.RELEASE));

        assertEquals(SiteQuarantine.OPERATION_FAILED, error.getMessage());
        assertNull(error.getExtensions());
    }

    /** f1: neither the error nor the log line quotes the message of the failure, which may hold a value. */
    @Test
    void aFailedOperationNeverQuotesTheMessageOfTheFailure() {
        String id = idOf(inState(FORM, HeldState.NEEDS_REVIEW));
        refusal = new IllegalStateException("The target refused the value Ada");
        SiteQuarantine site = site();

        DataFetchingException error = assertThrows(DataFetchingException.class,
                () -> site.operate(id, GqlOperation.RELEASE));

        assertEquals(SiteQuarantine.OPERATION_FAILED, error.getMessage());
        List<Object> logged = loggedArguments();
        assertTrue(logged.contains(IllegalStateException.class.getName()), "the class of the failure in the log line");
        assertFalse(logged.toString().contains("Ada"), "the message of the failure in the log line");
    }

    /** f16: an operation that ran, and whose submission cannot be read again, says it ran. */
    @Test
    void anOperationThatRanAndCannotBeReadAgainSaysItRan() {
        Held held = inState(FORM, HeldState.NEEDS_REVIEW);
        refusal = null;
        SiteQuarantine site = new SiteQuarantine(SITE, new SiteQuarantine.Services(stores, stores, stores,
                (path, operation) -> {
                    OperationResult result = operate(path, operation);
                    stores.broken.add(path);
                    return result;
                }, this::purge, managers, (siteKey, formId) -> facts), log);

        String id = idOf(held);
        DataFetchingException error = assertThrows(DataFetchingException.class,
                () -> site.operate(id, GqlOperation.REJECT));

        assertEquals(SiteQuarantine.RAN_NOT_READ, error.getMessage());
        assertEquals("rejected", held.state, "the operation ran");
    }

    /** Round 3: an operation that ran, whose audit, decision or outcomes cannot be read, says that it ran. */
    @Test
    void anOperationThatRanAndWhoseRecordsCannotBeReadSaysItRan() {
        String id = idOf(inState(FORM, HeldState.NEEDS_REVIEW));
        CheckStore failingDetails = (CheckStore) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{CheckStore.class}, (proxy, method, args) -> {
                    if ("details".equals(method.getName())) {
                        throw new QuarantineStoreException("Could not read the records");
                    }
                    try {
                        return method.invoke(stores, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        SiteQuarantine site = new SiteQuarantine(SITE, new SiteQuarantine.Services(stores, failingDetails, stores,
                this::operate, this::purge, managers, (siteKey, formId) -> facts), log);

        DataFetchingException error = assertThrows(DataFetchingException.class,
                () -> site.operate(id, GqlOperation.REJECT));

        assertEquals(SiteQuarantine.RAN_NOT_READ, error.getMessage());
        assertEquals(List.of("reject " + stores.held.values().iterator().next().path), operated, "the operation ran");
    }

    /** f23: a failure that is not one of the store answers the fixed message, and logs its class alone. */
    @Test
    void anUnexpectedFailureOfAReadAnswersTheFixedMessage() {
        inState(FORM, HeldState.NEEDS_REVIEW);
        SiteQuarantine site = new SiteQuarantine(SITE, new SiteQuarantine.Services(stores, stores,
                new HeldQueries() {
                    @Override
                    public List<HeldRecord> page(String siteKey, String formId, Set<String> states, int offset,
                                                 int limit, boolean newestFirst) {
                        throw new NullPointerException(VALUE_MESSAGE);
                    }

                    @Override
                    public long count(String siteKey, String formId, Set<String> states) {
                        throw new NullPointerException(VALUE_MESSAGE);
                    }

                    @Override
                    public List<String> formIds(String siteKey) {
                        throw new NullPointerException(VALUE_MESSAGE);
                    }

                    @Override
                    public List<HeldRecord> finished(String siteKey, String formId, Instant createdBefore,
                                                     int offset, int limit) {
                        throw new NullPointerException(VALUE_MESSAGE);
                    }

                    @Override
                    public List<HeldRecord> due(String siteKey, String formId, Instant now, boolean ignoreSchedule,
                                                int limit) {
                        throw new NullPointerException(VALUE_MESSAGE);
                    }
                }, this::operate, this::purge, managers, (siteKey, formId) -> facts), log);

        assertEquals(SiteQuarantine.READ_FAILED,
                assertThrows(DataFetchingException.class, () -> site.page(null, null, 0, 25, null)).getMessage());
        assertEquals(SiteQuarantine.READ_FAILED, assertThrows(DataFetchingException.class, site::counts).getMessage());
        assertEquals(SiteQuarantine.READ_FAILED, assertThrows(DataFetchingException.class, site::forms).getMessage());
        List<Object> logged = loggedArguments();
        assertTrue(logged.contains(NullPointerException.class.getName()), "the class of the failure in the log line");
        assertFalse(logged.toString().contains("Ada"), "the message of the failure in the log line");
    }

    @Test
    void thePurgeIsForServerAdministratorsAlone() {
        Held rejected = inState(FORM, HeldState.REJECTED);
        inState(FORM, HeldState.COMPLETED);

        SiteQuarantine site = site();
        BaseGqlClientException error = assertThrows(BaseGqlClientException.class, () -> site.purge(0));
        assertEquals(SiteQuarantine.ADMINISTRATORS_ONLY, error.getMessage());
        assertEquals(Map.of(Refusal.EXTENSION_KEY, "FORBIDDEN"), error.getExtensions());
        assertEquals(2, stores.held.size(), "nothing purged");

        managers.administrator = true;
        assertThrows(DataFetchingException.class, () -> site.purge(-1), "a negative limit");
        GqlPurgeReport report = site().purge(0);
        assertEquals(List.of(idOf(rejected)), report.getPurged());
        assertEquals(0, report.getRetentionDays());
        assertEquals(GqlRetentionLimit.CALL, report.getLimit());
        assertEquals(1, stores.held.size());
    }

    /** #506: a purge that kept the limit of the platform because the site could not be read says so. */
    @Test
    void aPurgeUnderThePlatformLimitOfAnUnreadSiteSaysSo() {
        QuarantineRetention retention = new QuarantineRetention();
        retention.setStore(stores);
        retention.setCheckStore(stores);
        retention.setQueries(stores);
        retention.setSites(new QuarantineSites() {
            @Override
            public List<String> withTree() {
                return List.of(SITE);
            }

            @Override
            public boolean anyDue(String siteKey, Instant now) {
                return false;
            }

            @Override
            public OptionalLong retentionDays(String siteKey) throws QuarantineStoreException {
                throw new QuarantineStoreException("The site settings cannot be read");
            }
        });
        managers.administrator = true;
        SiteQuarantine site = new SiteQuarantine(SITE, new SiteQuarantine.Services(stores, stores, stores,
                this::operate, retention::purge, managers, (siteKey, formId) -> facts), log);

        GqlPurgeReport report = site.purge(null);

        assertEquals(GqlRetentionLimit.PLATFORM_UNREAD, report.getLimit());
        assertEquals(retention.retentionDays(), report.getRetentionDays(), "the limit of the platform");
        assertEquals(GqlRetentionLimit.CALL, site.purge(7).getLimit(), "a limit given for the call reads no site");
    }

    @Test
    void everyLimitOfTheRetentionHasItsName() {
        for (QuarantineRetention.Limit limit : QuarantineRetention.Limit.values()) {
            assertEquals(limit.name(), GqlRetentionLimit.of(limit).name());
        }
        assertEquals(QuarantineRetention.Limit.values().length, GqlRetentionLimit.values().length);
    }

    // --- a run that holds the site: each refusal of the operations answers the conflict, never the failure ---

    /** The quarantine of the site over the operations of the module, as the API wires them. */
    private SiteQuarantine withTheOperations() {
        QuarantineOperations operations = InMemoryOperations.of(stores, managers, runLock, siteLocks,
                Clock.fixed(NOW, ZoneOffset.UTC));
        return new SiteQuarantine(SITE, new SiteQuarantine.Services(stores, stores, stores, operations::apply,
                this::purge, managers, (siteKey, formId) -> facts), log);
    }

    /**
     * The operation answers the code CONFLICT, which the manager screen reads as "the submission changed, reload", with
     * the message of the conflict, and not the fixed message of a failure.
     */
    private static void assertConflict(SiteQuarantine site, String id, GqlOperation operation, String conflict) {
        BaseGqlClientException error = assertThrows(BaseGqlClientException.class, () -> site.operate(id, operation));
        assertEquals(Map.of(Refusal.EXTENSION_KEY, "CONFLICT"), error.getExtensions());
        assertNotEquals(SiteQuarantine.OPERATION_FAILED, error.getMessage());
        assertTrue(error.getMessage().contains(conflict), error.getMessage());
    }

    @Test
    void anOperationWhileAPassOfTheRunHoldsTheSiteAnswersTheConflict() throws InterruptedException {
        Held held = inState(FORM, HeldState.RELEASING);
        SiteQuarantine site = withTheOperations();
        CountDownLatch taken = new CountDownLatch(1);
        CountDownLatch end = new CountDownLatch(1);
        Thread pass = new Thread(() -> {
            ReentrantLock lock = siteLocks.of(SITE);
            lock.lock();
            try {
                taken.countDown();
                end.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                lock.unlock();
            }
        });
        pass.start();
        taken.await();
        try {
            assertConflict(site, idOf(held), GqlOperation.RESUME, "in progress");
            assertEquals("releasing", held.state);
        } finally {
            end.countDown();
            pass.join();
        }
    }

    @Test
    void anOperationWhileARunOfAnotherServerHoldsTheSiteAnswersTheConflict() {
        Held held = inState(FORM, HeldState.RELEASING);
        runLock.heldElsewhere.add(SITE);

        assertConflict(withTheOperations(), idOf(held), GqlOperation.RESUME, "in progress");
        assertEquals("releasing", held.state);
    }

    @Test
    void anOperationOnASubmissionThatARunMovedFirstAnswersTheConflict() {
        Held held = inState(FORM, HeldState.NEEDS_REVIEW);
        // a run on another server moved it back to checking between the read of the operation and its move
        stores.beforeStateWrite = () -> held.state = HeldState.CHECKING.value();

        assertConflict(withTheOperations(), idOf(held), GqlOperation.REJECT, "reload");
        assertEquals("checking", held.state);
    }

    @Test
    void aReleaseThatLostTheLockOfTheRunAnswersTheConflict() {
        Held held = inState(FORM, HeldState.RELEASING);
        // the lease is no longer valid where it was granted: another server took the lock of the run
        runLock.valid = false;

        assertConflict(withTheOperations(), idOf(held), GqlOperation.RESUME, SiteQuarantine.RUN_STOPPED);
        assertEquals("releasing", held.state);
        assertEquals(List.of("resume"), held.audit.stream().map(AuditRecord::operation).toList(),
                "the stopped resume names its manager");
    }

    @Test
    void aFailureOfTheStoreAnswersAFixedMessage() {
        Held held = inState(FORM, HeldState.NEEDS_REVIEW);
        GqlHeldSubmission submission = site().submission(idOf(held));
        stores.broken.add(held.path);

        DataFetchingException error = assertThrows(DataFetchingException.class, submission::getAudit);

        assertEquals(SiteQuarantine.READ_FAILED, error.getMessage());
    }

    /** The file access of the site and of each form: download unless a form lowers it; each read counted. */
    private static final class FakeFileAccess implements FileAccessSource {
        FileAccess site = FileAccess.DOWNLOAD;
        final Map<String, FileAccess> forms = new HashMap<>();
        final List<String> reads = new ArrayList<>();
        boolean unreadableForm;
        boolean unreadableSite;

        @Override
        public FileAccess ofSite(String siteKey) {
            reads.add("site");
            if (unreadableSite) {
                throw new IllegalStateException("The file access of site " + siteKey + " cannot be read");
            }
            return site;
        }

        @Override
        public FileAccess ofForm(String siteKey, String formId, FileAccess siteAccess) {
            reads.add(formId);
            if (unreadableForm) {
                throw new IllegalStateException("The file access of form " + formId + " cannot be read");
            }
            return FileAccess.effective(siteAccess, null, forms.get(formId));
        }
    }

    private final FakeFileAccess fileAccess = new FakeFileAccess();

    private SiteQuarantine withFiles() {
        return site().withFileAccess(fileAccess);
    }

    @Test
    void withNoFileAccessNoFileOfTheSiteCanBeDownloaded() {
        Held held = inState(FORM, HeldState.NEEDS_REVIEW);
        managers.fileAccess = true;
        SiteQuarantine site = site();
        GqlQuarantine quarantine = new GqlQuarantine(site);

        assertEquals(GqlFileAccess.NONE, quarantine.getFileAccess());
        assertFalse(quarantine.isCanAccessFiles());
        assertEquals(GqlFileAccess.NONE, site.submission(idOf(held)).getFileAccess());
        assertFalse(site.submission(idOf(held)).isCanAccessFiles());
    }

    @Test
    void aReviewerWithTheFilePermissionCanDownloadTheFilesOfASubmissionInReview() {
        Held review = inState(FORM, HeldState.NEEDS_REVIEW);
        Held checking = inState(FORM, HeldState.CHECKING);
        managers.fileAccess = true;
        SiteQuarantine site = withFiles();

        assertEquals(GqlFileAccess.DOWNLOAD, new GqlQuarantine(site).getFileAccess());
        assertTrue(new GqlQuarantine(site).isCanAccessFiles());
        assertTrue(site.submission(idOf(review)).isCanAccessFiles());
        assertEquals(GqlFileAccess.DOWNLOAD, site.submission(idOf(checking)).getFileAccess());
        assertFalse(site.submission(idOf(checking)).isCanAccessFiles(), "a submission that does not wait for review");
    }

    @Test
    void aManagerWithoutTheFilePermissionCannotDownload() {
        Held review = inState(FORM, HeldState.NEEDS_REVIEW);
        SiteQuarantine site = withFiles();

        assertEquals(GqlFileAccess.DOWNLOAD, site.submission(idOf(review)).getFileAccess());
        assertFalse(site.submission(idOf(review)).isCanAccessFiles());
        assertFalse(new GqlQuarantine(site).isCanAccessFiles());
    }

    @Test
    void aFormThatLowersTheFileAccessHasNoDownloadWhileItsSiteHasOne() {
        Held lowered = inState(FORM, HeldState.NEEDS_REVIEW);
        Held other = inState(OTHER_FORM, HeldState.NEEDS_REVIEW);
        fileAccess.forms.put(FORM, FileAccess.NONE);
        managers.fileAccess = true;
        SiteQuarantine site = withFiles();

        assertEquals(GqlFileAccess.DOWNLOAD, new GqlQuarantine(site).getFileAccess());
        assertEquals(GqlFileAccess.NONE, site.submission(idOf(lowered)).getFileAccess());
        assertFalse(site.submission(idOf(lowered)).isCanAccessFiles());
        assertTrue(site.submission(idOf(other)).isCanAccessFiles());
    }

    @Test
    void aFileAccessThatCannotBeReadAnswersAnErrorAndNeverNone() {
        Held review = inState(FORM, HeldState.NEEDS_REVIEW);
        fileAccess.unreadableForm = true;
        managers.fileAccess = true;
        GqlHeldSubmission submission = withFiles().submission(idOf(review));

        DataFetchingException error = assertThrows(DataFetchingException.class, submission::getFileAccess);

        assertEquals(SiteQuarantine.READ_FAILED, error.getMessage());
    }

    @Test
    void aSiteSettingThatCannotBeReadAnswersAnErrorOnEveryFieldThatReadsIt() {
        Held review = inState(FORM, HeldState.NEEDS_REVIEW);
        fileAccess.unreadableSite = true;
        managers.fileAccess = true;
        SiteQuarantine site = withFiles();
        GqlQuarantine quarantine = new GqlQuarantine(site);
        GqlHeldSubmission submission = site.submission(idOf(review));

        for (Executable field : List.<Executable>of(quarantine::getFileAccess, quarantine::isCanAccessFiles,
                submission::isCanAccessFiles)) {
            assertEquals(SiteQuarantine.READ_FAILED, assertThrows(DataFetchingException.class, field).getMessage());
        }
    }

    @Test
    void theFileAccessAndThePermissionAreReadOncePerRequest() {
        Held first = inState(FORM, HeldState.NEEDS_REVIEW);
        Held second = inState(FORM, HeldState.NEEDS_REVIEW);
        managers.fileAccess = true;
        SiteQuarantine site = withFiles();

        site.submission(idOf(first)).isCanAccessFiles();
        site.submission(idOf(second)).isCanAccessFiles();
        new GqlQuarantine(site).isCanAccessFiles();
        new GqlQuarantine(site).getFileAccess();

        assertEquals(List.of("site", FORM), fileAccess.reads, "the site setting is read once, not once per form");
        assertEquals(1, managers.fileChecks);
    }

    @Test
    void aFailureOfThePermissionCheckAnswersAFixedMessage() {
        Held review = inState(FORM, HeldState.NEEDS_REVIEW);
        SiteQuarantine site = new SiteQuarantine(SITE, new SiteQuarantine.Services(stores, stores, stores,
                this::operate, this::purge, new FakeManagers() {
            @Override
            public boolean mayAccessFiles(String siteKey) {
                throw new IllegalStateException("Could not check the permission on site " + SITE);
            }
        }, (siteKey, formId) -> facts), log).withFileAccess(fileAccess);
        GqlHeldSubmission submission = site.submission(idOf(review));

        DataFetchingException error = assertThrows(DataFetchingException.class, submission::isCanAccessFiles);

        assertEquals(SiteQuarantine.READ_FAILED, error.getMessage());
    }
}
