package org.jahia.modules.formidable.quarantine.store;

import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.NodeIterator;
import javax.jcr.RepositoryException;
import javax.jcr.ValueFactory;
import javax.jcr.query.Query;
import javax.jcr.query.QueryManager;
import javax.jcr.query.RowIterator;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.GregorianCalendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeSet;

/**
 * The {@link HeldQueries} of the module: JCR-SQL2 queries on {@code fmdbq:heldSubmission} below the quarantine root
 * of the site, in live, with a system session. Every value that the caller gives, the form, the states and the time,
 * enters the query as a bound variable. The path of the root is the one literal, with each quote of the site key
 * doubled; a key that cannot name a node is refused. The root of the site scopes the query: the site key that a
 * held submission records is not indexed, so no constraint of the query reads it. A record of the page that names
 * another site, which only a damaged tree holds, is left out of the page after the read, as an opening by identifier
 * leaves it out; the counts and the total still count it, and a log line names its path. The due submissions of a
 * pass and the finished submissions that the retention reads are not filtered by the site they name: a pass moves a
 * held submission by its path, and the retention purges it by its path.
 */
@Component(service = HeldQueries.class, immediate = true)
public class JcrHeldQueries implements HeldQueries {

    static final String FORM_VARIABLE = "form";
    static final String STATE_VARIABLE = "state";
    /** The time that a statement compares a date to. */
    static final String NOW_VARIABLE = "now";
    private static final String AND_HELD = " AND held.[";
    /** The final states that the retention purges, in the order of their variables. */
    private static final List<String> FINAL = List.of(HeldStates.COMPLETED, HeldStates.REJECTED);
    /** Taken in before the time bound to {@link #NOW_VARIABLE}. */
    static final String CREATED_BEFORE = AND_HELD + QuarantineTree.CREATED_AT + "] < $" + NOW_VARIABLE;
    /** The states of a submission that a pass of the run takes. */
    private static final List<String> TAKEN = List.of(HeldStates.CHECKING, HeldStates.HELD);
    /** A next attempt that has come. */
    static final String ATTEMPT_CAME = AND_HELD +QuarantineTree.NEXT_ATTEMPT + "] <= $" + NOW_VARIABLE;
    /** No next attempt; never inside an OR: the query engine of Jahia drops the whole OR that holds a NOT. */
    static final String NO_ATTEMPT = " AND NOT held.[" + QuarantineTree.NEXT_ATTEMPT + "] IS NOT NULL";
    /** A next attempt, come or not. */
    static final String ANY_ATTEMPT = AND_HELD +QuarantineTree.NEXT_ATTEMPT + "] IS NOT NULL";
    /** The next attempt that comes first, then the oldest: the order of a pass among the submissions tried. */
    static final String BY_NEXT_ATTEMPT = " ORDER BY held.[" + QuarantineTree.NEXT_ATTEMPT + "] ASC, held.["
            + QuarantineTree.CREATED_AT + "] ASC";
    /** The order of a pass: no next attempt first, oldest first; then the next attempt that comes first. */
    private static final Comparator<HeldRecord> PASS_ORDER = Comparator
            .comparing(HeldRecord::nextAttempt, Comparator.nullsFirst(Comparator.<Instant>naturalOrder()))
            .thenComparing(HeldRecord::createdAt);

    /** Runs a statement with its bound values: the seam a unit test replaces. */
    interface Runner {
        long count(String statement, Map<String, String> values) throws RepositoryException;

        List<HeldRecord> page(String statement, Map<String, String> values, int offset, int limit)
                throws RepositoryException;

        /** The {@code formId} of each node that the statement selects. */
        List<String> formIds(String statement) throws RepositoryException;

        /**
         * A page of the records that the statement selects, {@code limit} at most from {@code offset}, with
         * {@code now} bound as a date when it is not null.
         */
        List<HeldRecord> records(String statement, Map<String, String> values, Instant now, int offset, int limit)
                throws RepositoryException;
    }

    /** One query of the due submissions: its statement, its values, and whether it compares a date to the time. */
    record DueQuery(String statement, Map<String, String> values, boolean bindsNow) {
    }

    private static final Logger log = LoggerFactory.getLogger(JcrHeldQueries.class);

    private final Runner runner;

    public JcrHeldQueries() {
        this.runner = new JcrRunner();
    }

    JcrHeldQueries(Runner runner) {
        this.runner = runner;
    }

    @Override
    public long count(String siteKey, String formId, Set<String> states) throws QuarantineStoreException {
        List<String> ordered = new ArrayList<>(new TreeSet<>(states));
        try {
            return runner.count(statement(siteKey, formId != null, ordered.size()), values(formId, ordered));
        } catch (RepositoryException e) {
            throw new QuarantineStoreException("Could not count the held submissions of site " + siteKey, e);
        }
    }

    @Override
    public List<HeldRecord> page(String siteKey, String formId, Set<String> states, int offset, int limit,
                                 boolean newestFirst) throws QuarantineStoreException {
        if (limit == 0) {
            return List.of();
        }
        List<String> ordered = new ArrayList<>(new TreeSet<>(states));
        try {
            return ofTheSite(siteKey, runner.page(statement(siteKey, formId != null, ordered.size(), newestFirst),
                    values(formId, ordered), offset, limit));
        } catch (RepositoryException e) {
            throw new QuarantineStoreException("Could not query the held submissions of site " + siteKey, e);
        }
    }

    @Override
    public List<String> formIds(String siteKey) throws QuarantineStoreException {
        try {
            return runner.formIds(formsStatement(siteKey));
        } catch (RepositoryException e) {
            throw new QuarantineStoreException("Could not list the forms of the quarantine of site " + siteKey, e);
        }
    }

    @Override
    public List<HeldRecord> finished(String siteKey, String formId, Instant createdBefore, int offset, int limit)
            throws QuarantineStoreException {
        try {
            return runner.records(statement(siteKey, true, FINAL.size(), false, CREATED_BEFORE), values(formId, FINAL),
                    createdBefore, offset, limit);
        } catch (RepositoryException e) {
            throw new QuarantineStoreException("Could not query the finished held submissions of site " + siteKey, e);
        }
    }

    /**
     * The three queries of the due submissions. The first selects a submission whose next attempt has come, or that
     * has a next attempt at all when the schedule is ignored, in the order of the next attempt. Then one query for
     * each state selects a submission with no next attempt, oldest first. The scheduled run asks them for one row at
     * most, a pass for its cap.
     *
     * @param formId the identifier of the one form, or {@code null} for every form of the site
     * @throws IllegalArgumentException when the site key could end the literal of a statement
     */
    static List<DueQuery> dueQueries(String siteKey, String formId, boolean ignoreSchedule) {
        boolean byForm = formId != null;
        List<DueQuery> queries = new ArrayList<>();
        String attempt = ignoreSchedule ? ANY_ATTEMPT : ATTEMPT_CAME;
        queries.add(new DueQuery(statement(siteKey, byForm, TAKEN.size(), attempt, BY_NEXT_ATTEMPT),
                values(formId, TAKEN), !ignoreSchedule));
        for (String state : TAKEN) {
            queries.add(new DueQuery(statement(siteKey, byForm, 1, false, NO_ATTEMPT), values(formId, List.of(state)),
                    false));
        }
        return queries;
    }

    /**
     * Runs each of {@link #dueQueries} for {@code limit} rows at most, keeps each record once by its path, and keeps
     * the {@code limit} first in the order of a pass: they are among the first rows of each query. A submission with
     * no next attempt comes first, oldest first, then the submission whose next attempt comes first, so that a
     * repeated pass that ignores the schedule reaches the submissions beyond its cap.
     */
    @Override
    public List<HeldRecord> due(String siteKey, String formId, Instant now, boolean ignoreSchedule, int limit)
            throws QuarantineStoreException {
        Map<String, HeldRecord> due = new LinkedHashMap<>();
        try {
            for (DueQuery query : dueQueries(siteKey, formId, ignoreSchedule)) {
                for (HeldRecord held : runner.records(query.statement(), query.values(),
                        query.bindsNow() ? now : null, 0, limit)) {
                    due.putIfAbsent(held.path(), held);
                }
            }
        } catch (RepositoryException e) {
            throw new QuarantineStoreException("Could not query the due held submissions of site " + siteKey, e);
        }
        return due.values().stream().sorted(PASS_ORDER).limit(limit).toList();
    }

    /** The statement of the folders of the forms: the children of the root of the site. It binds no value. */
    static String formsStatement(String siteKey) {
        return "SELECT * FROM [" + QuarantineTree.FORM_TYPE + "] AS form WHERE ISCHILDNODE(form, '"
                + checkedRoot(siteKey) + "')";
    }

    /**
     * The path of the root of the site as the body of a JCR-SQL2 string literal: a quote is doubled. Refused when the
     * key cannot name a node, so that the path names the root of that site only.
     */
    private static String checkedRoot(String siteKey) {
        if (!HeldIds.isNodeName(siteKey)) {
            throw new IllegalArgumentException("Not the name of a site node: " + siteKey);
        }
        return QuarantineTree.rootPath(siteKey).replace("'", "''");
    }

    /**
     * The statement: the held submissions below the root of the site that name the site, of one form when asked, in
     * one of the states when asked, oldest first.
     */
    static String statement(String siteKey, boolean byForm, int states) {
        return statement(siteKey, byForm, states, false);
    }

    /** The statement of {@link #statement(String, boolean, int)}, in the order asked for. */
    static String statement(String siteKey, boolean byForm, int states, boolean newestFirst) {
        return statement(siteKey, byForm, states, newestFirst, "");
    }

    /** The statement of {@link #statement(String, boolean, int, boolean)}, with one more condition before its order. */
    static String statement(String siteKey, boolean byForm, int states, boolean newestFirst, String condition) {
        return statement(siteKey, byForm, states, condition,
                " ORDER BY held.[" + QuarantineTree.CREATED_AT + (newestFirst ? "] DESC" : "] ASC"));
    }

    /** The statement with one more condition, in the order of {@code orderBy}. */
    private static String statement(String siteKey, boolean byForm, int states, String condition, String orderBy) {
        String root = checkedRoot(siteKey);
        StringBuilder sql = new StringBuilder("SELECT * FROM [").append(QuarantineTree.HELD_TYPE)
                .append("] AS held WHERE ISDESCENDANTNODE(held, '").append(root).append("')");
        if (byForm) {
            sql.append(AND_HELD).append(QuarantineTree.FORM_ID).append("] = $").append(FORM_VARIABLE);
        }
        for (int index = 0; index < states; index++) {
            sql.append(index == 0 ? " AND (" : " OR ").append("held.[").append(QuarantineTree.STATE).append("] = $")
                    .append(STATE_VARIABLE).append(index);
        }
        if (states > 0) {
            sql.append(')');
        }
        return sql.append(condition).append(orderBy).toString();
    }

    static Map<String, String> values(String formId, List<String> states) {
        Map<String, String> values = new LinkedHashMap<>();
        if (formId != null) {
            values.put(FORM_VARIABLE, formId);
        }
        for (int index = 0; index < states.size(); index++) {
            values.put(STATE_VARIABLE + index, states.get(index));
        }
        return values;
    }

    /** The time as a JCR date, in UTC. */
    static Calendar utc(Instant at) {
        GregorianCalendar calendar = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        calendar.setTimeInMillis(at.toEpochMilli());
        return calendar;
    }

    /** The records that name the site, as an opening by identifier requires; any other is logged and left out. */
    static List<HeldRecord> ofTheSite(String siteKey, List<HeldRecord> records) {
        List<HeldRecord> kept = new ArrayList<>();
        for (HeldRecord held : records) {
            if (siteKey.equals(held.siteKey())) {
                kept.add(held);
            } else if (log.isWarnEnabled()) {
                log.warn("The held submission at {} does not name site {}: left out of the page", held.path(), siteKey);
            }
        }
        return kept;
    }

    /** The runner on the repository: the live workspace, with a system session. Covered by the Cypress specs. */
    private static final class JcrRunner implements Runner {

        private static <T> T inLiveSystemSession(JCRCallback<T> callback) throws RepositoryException {
            return JCRTemplate.getInstance().doExecuteWithSystemSessionAsUser(null, JcrQuarantineStore.LIVE_WORKSPACE,
                    null, callback);
        }

        private static Query query(JCRSessionWrapper session, String statement, Map<String, String> values)
                throws RepositoryException {
            QueryManager manager = session.getWorkspace().getQueryManager();
            Query query = manager.createQuery(statement, Query.JCR_SQL2);
            ValueFactory factory = session.getValueFactory();
            for (Map.Entry<String, String> value : values.entrySet()) {
                query.bindValue(value.getKey(), factory.createValue(value.getValue()));
            }
            return query;
        }

        @Override
        public long count(String statement, Map<String, String> values) throws RepositoryException {
            return inLiveSystemSession(session -> {
                RowIterator rows = query(session, statement, values).execute().getRows();
                long size = rows.getSize();
                if (size >= 0) {
                    return size;
                }
                // the repository did not compute the size: the rows are counted, no node is read
                long counted = 0;
                while (rows.hasNext()) {
                    rows.nextRow();
                    counted++;
                }
                return counted;
            });
        }

        @Override
        public List<HeldRecord> page(String statement, Map<String, String> values, int offset, int limit)
                throws RepositoryException {
            return inLiveSystemSession(session -> {
                Query query = query(session, statement, values);
                query.setOffset(offset);
                query.setLimit(limit);
                List<HeldRecord> records = new ArrayList<>();
                NodeIterator nodes = query.execute().getNodes();
                while (nodes.hasNext()) {
                    records.add(JcrQuarantineStore.recordOf((JCRNodeWrapper) nodes.nextNode()));
                }
                return records;
            });
        }

        @Override
        public List<String> formIds(String statement) throws RepositoryException {
            return inLiveSystemSession(session -> {
                List<String> formIds = new ArrayList<>();
                NodeIterator nodes = query(session, statement, Map.of()).execute().getNodes();
                while (nodes.hasNext()) {
                    JCRNodeWrapper form = (JCRNodeWrapper) nodes.nextNode();
                    if (form.hasProperty(QuarantineTree.FORM_ID)) {
                        formIds.add(form.getProperty(QuarantineTree.FORM_ID).getString());
                    }
                }
                return formIds;
            });
        }

        @Override
        public List<HeldRecord> records(String statement, Map<String, String> values, Instant now, int offset,
                                        int limit) throws RepositoryException {
            return inLiveSystemSession(session -> {
                Query query = query(session, statement, values);
                if (now != null) {
                    query.bindValue(NOW_VARIABLE, session.getValueFactory().createValue(utc(now)));
                }
                query.setOffset(offset);
                query.setLimit(limit);
                List<HeldRecord> records = new ArrayList<>();
                NodeIterator nodes = query.execute().getNodes();
                while (nodes.hasNext()) {
                    records.add(JcrQuarantineStore.recordOf((JCRNodeWrapper) nodes.nextNode()));
                }
                return records;
            });
        }
    }
}
