package org.jahia.modules.formidable.quarantine.run;

import org.jahia.modules.formidable.engine.api.HeldSubmission;
import org.jahia.modules.formidable.engine.api.SubmissionOrigin;
import org.jahia.modules.formidable.engine.api.SubmittedFile;
import org.jahia.modules.formidable.quarantine.store.AuditRecord;
import org.jahia.modules.formidable.quarantine.store.CheckStore;
import org.jahia.modules.formidable.quarantine.store.DecisionRecord;
import org.jahia.modules.formidable.quarantine.store.HeldDetails;
import org.jahia.modules.formidable.quarantine.store.HeldFile;
import org.jahia.modules.formidable.quarantine.store.HeldFiles;
import org.jahia.modules.formidable.quarantine.store.HeldQueries;
import org.jahia.modules.formidable.quarantine.store.HeldRecord;
import org.jahia.modules.formidable.quarantine.store.HeldStates;
import org.jahia.modules.formidable.quarantine.store.ItemRecord;
import org.jahia.modules.formidable.quarantine.store.OutcomeRecord;
import org.jahia.modules.formidable.quarantine.store.QuarantineStore;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.jahia.modules.formidable.quarantine.store.ScopedStreams;
import org.jahia.modules.formidable.quarantine.store.StaleStateException;
import org.jahia.modules.formidable.quarantine.store.Sha256;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The two stores of the module in memory, for the tests of the run: the state, the attempts, the checkpoints, the
 * values, the bytes, the outcomes and the decision of each held submission. A path listed in {@link #broken} refuses
 * every call, as a repository that cannot read the node.
 */
public final class InMemoryQuarantine implements QuarantineStore, CheckStore, HeldQueries, HeldFiles {

    public static final String SITE = "site";
    public static final String SECRET = "sensitive-value-of-the-test";

    /** Runs before each read of a held file, as another server that saves between two reads. */
    public Runnable beforeFileRead;
    /** The paths whose held file another session changes during the read, which the read then refuses. */
    public final Set<String> staleOnFileRead = new HashSet<>();
    /** The number of reads of a held file. */
    public int fileReads;

    @Override
    public Optional<HeldFile> read(String path, String itemName) throws QuarantineStoreException {
        fileReads++;
        if (beforeFileRead != null) {
            beforeFileRead.run();
        }
        if (staleOnFileRead.contains(path)) {
            throw new StaleStateException("Could not read the item " + itemName + ": the held submission changed");
        }
        Held one = held.get(path);
        int index = one == null ? -1 : one.itemNames.indexOf(itemName);
        if (index < 0) {
            return Optional.empty();
        }
        return Optional.of(new HeldFile(one.state, one.fileNames.get(index), one.sha256s.get(index),
                one.bytes.get(index)));
    }

    /** One held submission. */
    public static final class Held {
        public final String path;
        public final String formId;
        /** The time of intake; a test of the retention moves it back with the last change. */
        public Instant createdAt;
        public String state = HeldStates.HELD;
        public Instant changedAt;
        public int attempts;
        public Instant nextAttempt;
        public int completedActions;
        public boolean valuesPresent = true;
        /** The site the record names: the site of its path, unless a test makes them differ. */
        public String siteKey = SITE;
        /** The public values the visitor sent. */
        public Map<String, List<String>> values = Map.of("fullName", List.of("Ada"));
        /** True once the bytes were dropped so that the values go out alone. */
        public boolean valuesOnly;
        final List<String> itemNames = new ArrayList<>();
        final List<String> mimeTypes = new ArrayList<>();
        final List<String> fileNames = new ArrayList<>();
        final List<String> sha256s = new ArrayList<>();
        public final List<byte[]> bytes = new ArrayList<>();
        public final Map<String, OutcomeRecord> outcomes = new LinkedHashMap<>();
        public DecisionRecord decision;
        final List<Integer> checkpoints = new ArrayList<>();
        public final List<String> states = new ArrayList<>();
        public final List<AuditRecord> audit = new ArrayList<>();

        Held(String path, String formId, Instant createdAt) {
            this.path = path;
            this.formId = formId;
            this.createdAt = createdAt;
        }

        public boolean anyBytes() {
            return bytes.stream().anyMatch(b -> b != null);
        }
    }

    public final Map<String, Held> held = new LinkedHashMap<>();
    public final Set<String> broken = new HashSet<>();
    /** The paths whose values and bytes the store fails to delete, as a repository that refuses the save. */
    public final Set<String> failingDeletion = new HashSet<>();
    /** The paths whose release of the values alone the store fails to save, as a repository that refuses the save. */
    public final Set<String> failingValuesRelease = new HashSet<>();
    /** The paths whose audit records the store fails to write. */
    public final Set<String> failingAudit = new HashSet<>();
    /** The paths whose audit records fail with an unchecked exception, as a session that breaks. */
    public final Set<String> brokenAudit = new HashSet<>();
    private int count;

    /** Holds a submission of the form with one file per text, each a text file. */
    public Held hold(String formId, String... texts) {
        // the name of a held node as the JCR store writes it: held-<uuid>
        Held one = new Held(rootOf(SITE) + formId + "/2026/11/19/held-"
                + String.format("00000000-0000-4000-8000-%012d", count),
                formId, Instant.parse("2026-11-19T10:00:00Z").plusSeconds(count));
        count++;
        for (String text : texts) {
            addItem(one, "text/plain", text.getBytes(StandardCharsets.UTF_8));
        }
        held.put(one.path, one);
        return one;
    }

    void addItem(Held one, String mimeType, byte[] data) {
        addItem(one, "item" + one.itemNames.size() + ".txt", mimeType, data);
    }

    /** Adds an item of that name and declared type. */
    public void addItem(Held one, String fileName, String mimeType, byte[] data) {
        one.fileNames.add(fileName);
        one.itemNames.add("item" + one.itemNames.size());
        one.mimeTypes.add(mimeType);
        one.sha256s.add(Sha256.hex(data));
        one.bytes.add(data);
    }

    private Held get(String path) throws QuarantineStoreException {
        if (broken.contains(path)) {
            throw new QuarantineStoreException("Could not read the held submission at " + path);
        }
        Held one = held.get(path);
        if (one == null) {
            throw new QuarantineStoreException("No held submission at " + path);
        }
        return one;
    }

    @Override
    public String hold(HeldSubmission submission) {
        throw new UnsupportedOperationException("The run never holds");
    }

    @Override
    public Optional<HeldSubmission> read(String path) throws QuarantineStoreException {
        Held one = get(path);
        List<SubmittedFile> files = new ArrayList<>();
        for (int i = 0; i < one.bytes.size(); i++) {
            if (one.bytes.get(i) != null && !lostOnRead.contains(one.path + "/" + one.itemNames.get(i))) {
                files.add(new SubmittedFile("document", one.fileNames.get(i), one.mimeTypes.get(i),
                        bytesOf(one, i)));
            }
        }
        Map<String, List<String>> values = one.valuesPresent ? one.values : Map.of();
        Map<String, List<String>> sensitive = one.valuesPresent ? Map.of("password", List.of(SECRET)) : Map.of();
        return Optional.of(new HeldSubmission(one.formId, SITE, Locale.ENGLISH, values, sensitive, files,
                new SubmissionOrigin(null, null, null)));
    }

    /**
     * The items, by path and item name, whose bytes the record still says present and that {@link #read} leaves out:
     * a binary that went between the two reads of the release.
     */
    public final Set<String> lostOnRead = new HashSet<>();

    /** The bytes the release reads into memory for the engine: the generated bytes of a large item. */
    private byte[] bytesOf(Held one, int index) {
        LargeBytes generated = large.get(one.path + "/" + one.itemNames.get(index));
        return generated != null ? generated.toArray() : one.bytes.get(index);
    }

    @Override
    public Optional<HeldRecord> heldRecord(String path) throws QuarantineStoreException {
        if (!held.containsKey(path) && !broken.contains(path)) {
            // as the JCR store: a path that names no held submission answers nothing
            return Optional.empty();
        }
        Held one = get(path);
        List<ItemRecord> items = new ArrayList<>();
        for (int i = 0; i < one.itemNames.size(); i++) {
            items.add(new ItemRecord(one.itemNames.get(i), "document", one.fileNames.get(i),
                    one.mimeTypes.get(i), 10, one.sha256s.get(i), one.bytes.get(i) != null));
        }
        return Optional.of(new HeldRecord(one.path, one.formId, one.siteKey, one.state, one.createdAt, one.attempts,
                one.nextAttempt, one.completedActions, List.of("fullName"), List.of("password"), one.valuesPresent,
                items, one.changedAt != null ? one.changedAt : one.createdAt));
    }

    @Override
    public List<HeldRecord> list(String siteKey, String formId) throws QuarantineStoreException {
        listCalls++;
        List<HeldRecord> records = new ArrayList<>();
        for (Held one : held.values()) {
            if (one.formId.equals(formId)) {
                records.add(recordEvenIfBroken(one));
            }
        }
        return records;
    }

    /** A broken path is still listed: the run fails on it, not the listing. */
    private HeldRecord recordEvenIfBroken(Held one) throws QuarantineStoreException {
        boolean wasBroken = broken.remove(one.path);
        try {
            return heldRecord(one.path).orElseThrow();
        } finally {
            if (wasBroken) {
                broken.add(one.path);
            }
        }
    }

    @Override
    public void setState(String path, String expected, String state) throws QuarantineStoreException {
        Held one = get(path);
        refuseUnlessStored(one, expected);
        one.state = state;
        one.states.add(state);
        one.changedAt = changedAt;
    }

    /**
     * The compare of a compare-and-set. {@link #beforeStateWrite} runs first, so a test moves the submission under the
     * mover, as another server would.
     */
    private void refuseUnlessStored(Held one, String expected) throws StaleStateException {
        Runnable concurrent = beforeStateWrite;
        beforeStateWrite = null;
        if (concurrent != null) {
            concurrent.run();
        }
        if (!expected.equals(one.state)) {
            throw new StaleStateException(one.path + " is " + one.state + ", not " + expected);
        }
    }

    /** Runs once, before the next state write: another run or operation that moves the submission first. */
    public Runnable beforeStateWrite;

    /** The number of calls of {@link #list}, the walk of every record of a form. */
    public int listCalls;

    /** The time setState writes as the last change. */
    public Instant changedAt = Instant.parse("2026-11-19T12:00:00Z");

    @Override
    public void purge(String path) throws QuarantineStoreException {
        get(path);
        held.remove(path);
    }

    @Override
    public void restartChecks(String path, String expected, String state) throws QuarantineStoreException {
        Held one = get(path);
        refuseUnlessStored(one, expected);
        one.attempts = 0;
        one.nextAttempt = null;
        one.outcomes.values().removeIf(outcome -> !OutcomeRecord.PASS.equals(outcome.outcome()));
        one.state = state;
        one.states.add(state);
        one.changedAt = changedAt;
    }

    @Override
    public void setAttempts(String path, int attempts, Instant nextAttempt) throws QuarantineStoreException {
        Held one = get(path);
        one.attempts = attempts;
        one.nextAttempt = nextAttempt;
    }

    @Override
    public void setCompletedActions(String path, int completedActions) throws QuarantineStoreException {
        Held one = get(path);
        one.completedActions = completedActions;
        one.checkpoints.add(completedActions);
    }

    @Override
    public void finish(String path, String expected, String state) throws QuarantineStoreException {
        Held one = get(path);
        refuseUnlessStored(one, expected);
        if (failingDeletion.contains(path)) {
            throw new QuarantineStoreException("Could not delete the values of the held submission at " + path);
        }
        one.state = state;
        one.states.add(state);
        one.changedAt = changedAt;
        one.valuesPresent = false;
        for (int i = 0; i < one.bytes.size(); i++) {
            one.bytes.set(i, null);
        }
    }

    private Map<String, List<String>> publicValues(String path) {
        Held one = held.get(path);
        return one != null && one.valuesPresent ? Map.of("fullName", List.of("Ada")) : Map.of();
    }

    @Override
    public void startValuesRelease(String path, String expectedState, String state) throws QuarantineStoreException {
        Held one = get(path);
        if (failingValuesRelease.contains(path)) {
            throw new QuarantineStoreException("Could not start the release of the values of " + path);
        }
        if (!expectedState.equals(one.state)) {
            throw new QuarantineStoreException("The held submission at " + path + " is " + one.state);
        }
        for (int i = 0; i < one.bytes.size(); i++) {
            one.bytes.set(i, null);
        }
        one.valuesOnly = true;
        one.state = state;
        one.states.add(state);
        one.changedAt = changedAt;
    }

    @Override
    public boolean valuesOnly(String path) throws QuarantineStoreException {
        return get(path).valuesOnly;
    }

    @Override
    public List<String> forms(String siteKey) {
        List<String> forms = new ArrayList<>();
        for (Held one : held.values()) {
            if (!forms.contains(one.formId)) {
                forms.add(one.formId);
            }
        }
        return forms;
    }

    @Override
    public List<OutcomeRecord> outcomes(String path) throws QuarantineStoreException {
        return List.copyOf(get(path).outcomes.values());
    }

    @Override
    public void writeOutcome(String path, OutcomeRecord outcome) throws QuarantineStoreException {
        if (failingOutcome.contains(outcome.itemName())) {
            throw new QuarantineStoreException("Could not write the outcome of " + outcome.itemName() + " at " + path);
        }
        get(path).outcomes.put(outcome.itemName() + "/" + outcome.checkName(), outcome);
    }

    /** The items whose outcome the store fails to write. */
    public final Set<String> failingOutcome = new HashSet<>();

    @Override
    public Optional<DecisionRecord> decision(String path) throws QuarantineStoreException {
        return Optional.ofNullable(get(path).decision);
    }

    @Override
    public void writeDecision(String path, DecisionRecord decision) throws QuarantineStoreException {
        if (failingDecision.contains(path)) {
            throw new QuarantineStoreException("Could not write the decision of the held submission at " + path);
        }
        get(path).decision = decision;
    }

    /** The paths whose decision the store fails to write. */
    public final Set<String> failingDecision = new HashSet<>();

    @Override
    public List<AuditRecord> audit(String path) throws QuarantineStoreException {
        return List.copyOf(get(path).audit);
    }

    @Override
    public void writeAudit(String path, AuditRecord audit) throws QuarantineStoreException {
        if (failingAudit.contains(path)) {
            throw new QuarantineStoreException("Could not write the audit record at " + path);
        }
        if (brokenAudit.contains(path)) {
            throw new IllegalStateException("The session of the audit record at " + path + " is broken");
        }
        get(path).audit.add(audit);
    }

    @Override
    public Map<String, HeldDetails> details(Collection<String> paths, Set<String> withValues)
            throws QuarantineStoreException {
        detailReads++;
        Map<String, HeldDetails> details = new LinkedHashMap<>();
        for (String path : paths) {
            if (held.containsKey(path) || broken.contains(path)) {
                Held one = get(path);
                details.put(path, new HeldDetails(List.copyOf(one.outcomes.values()), one.decision,
                        List.copyOf(one.audit), withValues.contains(path) ? publicValues(path) : Map.of()));
            }
        }
        return details;
    }

    /** The number of calls of {@link #details}: one per page, not one per submission. */
    public int detailReads;

    /**
     * The raw result of the query of the held submissions: below the root of the site, of the form, in the states, by
     * time of intake in the order that {@code newestFirst} asks for. The filter on the site that each record names is
     * the one of {@code JcrHeldQueries}, which its own test covers: this double does not repeat it.
     */
    @Override
    public List<HeldRecord> page(String siteKey, String formId, Set<String> states, int offset, int limit,
                                 boolean newestFirst) {
        List<HeldRecord> matching = new ArrayList<>(matching(siteKey, formId, states));
        if (newestFirst) {
            Collections.reverse(matching);
        }
        return matching.stream().skip(offset).limit(limit).toList();
    }

    @Override
    public long count(String siteKey, String formId, Set<String> states) {
        return matching(siteKey, formId, states).size();
    }

    /**
     * The finished submissions as the query of {@code JcrHeldQueries} selects them, whose own test covers the
     * statement: of the form, in state {@code completed} or {@code rejected}, taken in before {@code createdBefore},
     * oldest first, a page of them. A form of {@link #finishedRefused} fails as the repository would.
     */
    @Override
    public List<HeldRecord> finished(String siteKey, String formId, Instant createdBefore, int offset, int limit)
            throws QuarantineStoreException {
        finishedPages.add(List.of(offset, limit));
        if (finishedRefused.contains(formId)) {
            throw new QuarantineStoreException("the index cannot be read");
        }
        return matching(siteKey, formId, Set.of(HeldStates.COMPLETED, HeldStates.REJECTED)).stream()
                .filter(one -> one.createdAt().isBefore(createdBefore))
                .sorted(Comparator.comparing(HeldRecord::createdAt)).skip(offset).limit(limit).toList();
    }

    /** The offset and the limit of each call of {@link #finished}. */
    public final List<List<Integer>> finishedPages = new ArrayList<>();
    /** The forms whose finished submissions cannot be read. */
    public final Set<String> finishedRefused = new LinkedHashSet<>();

    /** The number of calls of {@link #due}: one per pass. */
    public int dueCalls;
    /** The limit of each call of {@link #due}. */
    public final List<Integer> dueLimits = new ArrayList<>();
    /** Set, the query of the due submissions fails, as a repository that cannot run it. */
    public boolean dueRefused;
    /**
     * The paths that {@link #due} returns whatever their state and next attempt, as a search index that has not seen
     * their last change yet.
     */
    public final Set<String> staleInIndex = new HashSet<>();

    /**
     * The due submissions as the queries of {@code JcrHeldQueries} select them, whose own test covers the statements:
     * in state {@code held} or {@code checking}, with no next attempt or one not after {@code now} unless the
     * schedule is ignored; the {@code limit} first with no next attempt, oldest first, then by next attempt.
     */
    @Override
    public List<HeldRecord> due(String siteKey, String formId, Instant now, boolean ignoreSchedule, int limit)
            throws QuarantineStoreException {
        dueCalls++;
        dueLimits.add(limit);
        if (dueRefused) {
            throw new QuarantineStoreException("the due held submissions of the site cannot be queried");
        }
        List<HeldRecord> due = new ArrayList<>();
        for (HeldRecord one : matching(siteKey, formId, Set.of())) {
            boolean taken = HeldStates.HELD.equals(one.state()) || HeldStates.CHECKING.equals(one.state());
            boolean scheduled = ignoreSchedule || one.nextAttempt() == null || !one.nextAttempt().isAfter(now);
            if (taken && scheduled || staleInIndex.contains(one.path())) {
                due.add(one);
            }
        }
        return due.stream().sorted(Comparator.comparing(HeldRecord::nextAttempt,
                Comparator.nullsFirst(Comparator.<Instant>naturalOrder()))).limit(limit).toList();
    }

    /** The folders of the forms that a test made: the forms of its held submissions, and {@link #emptyForms}. */
    @Override
    public List<String> formIds(String siteKey) {
        Set<String> formIds = new LinkedHashSet<>(emptyForms);
        for (Held one : held.values()) {
            if (one.path.startsWith(rootOf(siteKey))) {
                formIds.add(one.formId);
            }
        }
        return List.copyOf(formIds);
    }

    /** The folders of forms that hold no submission, such as a form whose submissions the retention purged. */
    public final Set<String> emptyForms = new LinkedHashSet<>();

    /** The quarantine root of a site, with its trailing slash, as the JCR store writes it. */
    private static String rootOf(String siteKey) {
        return "/sites/" + siteKey + "/formidable-quarantine/";
    }

    private List<HeldRecord> matching(String siteKey, String formId, Set<String> states) {
        List<HeldRecord> matching = new ArrayList<>();
        for (Held one : held.values()) {
            boolean inSite = one.path.startsWith(rootOf(siteKey));
            boolean ofForm = formId == null || formId.equals(one.formId);
            if (inSite && ofForm && (states.isEmpty() || states.contains(one.state))) {
                matching.add(recordOf(one));
            }
        }
        matching.sort(Comparator.comparing(HeldRecord::createdAt));
        return matching;
    }

    private HeldRecord recordOf(Held one) {
        try {
            return recordEvenIfBroken(one);
        } catch (QuarantineStoreException e) {
            throw new IllegalStateException(e);
        }
    }

    /** How many times a work ran in {@link #withItems}, and whether one runs now. */
    public int itemSessions;
    public boolean itemSessionOpen;

    @Override
    public <T> T withItems(String path, ItemWork<T> work) throws QuarantineStoreException {
        Held one = get(path);
        itemSessions++;
        itemSessionOpen = true;
        try (ScopedStreams items = new ScopedStreams(itemName -> streamOf(one, itemName))) {
            return work.run(items);
        } finally {
            itemSessionOpen = false;
        }
    }

    /** The stream of an item; a stream over large bytes, when the test gave them, that refuses readAllBytes. */
    private InputStream streamOf(Held one, String itemName) throws QuarantineStoreException {
        int index = one.itemNames.indexOf(itemName);
        if (index < 0 || one.bytes.get(index) == null) {
            throw new QuarantineStoreException("No bytes for " + itemName);
        }
        LargeBytes bytes = large.get(one.path + "/" + itemName);
        return bytes != null ? bytes.open() : new ByteArrayInputStream(one.bytes.get(index));
    }

    /** The items whose bytes are a large generated stream, by path and item name. */
    public final Map<String, LargeBytes> large = new LinkedHashMap<>();

    /**
     * An item of the given size whose stream generates its bytes as it is read and fails on
     * {@link InputStream#readAllBytes()}: a check that reads the stream whole fails. The release reads the item into
     * memory through {@link #read}, as the engine needs, and that read is not a stream.
     */
    public static final class LargeBytes {
        private final long size;
        private final byte fill;

        public LargeBytes(long size, byte fill) {
            this.size = size;
            this.fill = fill;
        }

        /** The SHA-256 of the bytes, computed as a stream. */
        public String sha256() {
            try (InputStream in = open()) {
                return Sha256.hex(in);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        /** The bytes in memory, as the release reads them for the engine. */
        byte[] toArray() {
            byte[] bytes = new byte[Math.toIntExact(size)];
            Arrays.fill(bytes, fill);
            return bytes;
        }

        InputStream open() {
            return new InputStream() {
                private long left = size;

                @Override
                public int read() {
                    if (left == 0) {
                        return -1;
                    }
                    left--;
                    return fill & 0xff;
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    if (left == 0) {
                        return -1;
                    }
                    int count = (int) Math.min(len, left);
                    Arrays.fill(b, off, off + count, fill);
                    left -= count;
                    return count;
                }

                @Override
                public byte[] readAllBytes() {
                    throw new AssertionError("The whole item was read into memory");
                }

                @Override
                public byte[] readNBytes(int len) {
                    throw new AssertionError("The whole item was read into memory");
                }

                @Override
                public long transferTo(OutputStream out) {
                    throw new AssertionError("The whole item was copied");
                }
            };
        }
    }

    /** Holds a submission of the form with one large item of the given size, whose stream refuses readAllBytes. */
    public Held holdLarge(String formId, LargeBytes bytes) {
        Held one = hold(formId);
        one.itemNames.add("item0");
        one.fileNames.add("item0.bin");
        one.mimeTypes.add("application/octet-stream");
        one.sha256s.add(bytes.sha256());
        // a marker: the bytes are present; the stream of the large item and read() serve them
        one.bytes.add(new byte[0]);
        large.put(one.path + "/item0", bytes);
        return one;
    }
}
