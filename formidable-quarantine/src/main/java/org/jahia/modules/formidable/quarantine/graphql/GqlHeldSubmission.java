package org.jahia.modules.formidable.quarantine.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import org.jahia.modules.formidable.quarantine.chain.CheckTrace;
import org.jahia.modules.formidable.quarantine.ops.QuarantineOperations;
import org.jahia.modules.formidable.quarantine.state.HeldState;
import org.jahia.modules.formidable.quarantine.store.DecisionRecord;
import org.jahia.modules.formidable.quarantine.store.HeldDetails;
import org.jahia.modules.formidable.quarantine.store.HeldIds;
import org.jahia.modules.formidable.quarantine.store.HeldRecord;
import org.jahia.modules.formidable.quarantine.store.HeldStates;
import org.jahia.modules.formidable.quarantine.store.ItemRecord;
import org.jahia.modules.formidable.quarantine.store.OutcomeRecord;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One held submission, for a manager of its site. The record comes with it; the outcomes, the decision, the audit and
 * the values are read when a query first selects one of them, for every submission of the request at once, with the
 * system session of the store, inside the site that the resolver checked. Each field that computes answers a failure
 * with the fixed message of {@link SiteQuarantine}, but the trace of the checks, as {@link SiteQuarantine} states.
 */
@GraphQLName("FmdbqHeldSubmission")
@GraphQLDescription("A held submission of the quarantine: its state, its files and their checks, and its audit")
public class GqlHeldSubmission {

    private final SiteQuarantine site;
    private final HeldRecord held;

    GqlHeldSubmission(SiteQuarantine site, HeldRecord held) {
        this.site = site;
        this.held = held;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("The identifier of the held submission in its site: <formId>/YYYY/MM/DD/held-<uuid>")
    public String getId() {
        return site.guarded("name", () -> HeldIds.idOf(site.siteKey(), held.path()));
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("The identifier of the form")
    public String getFormId() {
        return held.formId();
    }

    @GraphQLField
    @GraphQLDescription("The title of the live form in the default language of the site; null when the form is gone")
    public String getFormTitle() {
        return site.form(held.formId()).title();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("The time of intake, ISO-8601 in UTC")
    public String getCreatedAt() {
        return instant(held.createdAt());
    }

    @GraphQLField
    @GraphQLDescription("The last change of the state, ISO-8601 in UTC")
    public String getChangedAt() {
        return instant(held.changedAt());
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("The state of the held submission")
    public GqlState getState() {
        return site.guarded("read the state", () -> GqlState.of(held.state()));
    }

    @GraphQLField
    @GraphQLDescription("The number of attempts of the checks so far")
    public int getAttempts() {
        return held.attempts();
    }

    @GraphQLField
    @GraphQLDescription("When the next attempt is due, ISO-8601 in UTC; null when none is")
    public String getNextAttempt() {
        return instant(held.nextAttempt());
    }

    @GraphQLField
    @GraphQLDescription("The number of actions after release that ran: the index a resume starts from")
    public int getCompletedActions() {
        return held.completedActions();
    }

    @GraphQLField
    @GraphQLDescription("The reason of the decision that stopped the run; null when there is none")
    public String getReason() {
        DecisionRecord decision = site.details(held.path()).decision();
        return decision == null ? null : decision.reason();
    }

    @GraphQLField
    @GraphQLDescription("The decision that stopped the run; null when there is none")
    public GqlDecision getDecision() {
        DecisionRecord decision = site.details(held.path()).decision();
        return decision == null ? null : new GqlDecision(decision);
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("The names of the public fields, in the order of the submission")
    public List<@GraphQLNonNull String> getFields() {
        return held.valueFields();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("The names of the sensitive fields: never their values")
    public List<@GraphQLNonNull String> getSensitiveFields() {
        return held.sensitiveFields();
    }

    @GraphQLField
    @GraphQLDescription("False once the values were deleted")
    public boolean isValuesPresent() {
        return held.valuesPresent();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("The files, in the order of the submission, with each check of the list of the form")
    public List<@GraphQLNonNull GqlFile> getFiles() {
        HeldDetails details = site.details(held.path());
        return site.guarded("read the files", () -> {
            List<GqlFile> files = new ArrayList<>();
            for (ItemRecord item : held.items()) {
                files.add(new GqlFile(item,
                        () -> site.guarded("read the checks", () -> checksOf(item, held.items(), details.outcomes(),
                                site.traces(held, details).getOrDefault(item.name(), List.of()),
                                site.form(held.formId()).checkTypes())),
                        () -> site.traces(held, details).containsKey(item.name())));
            }
            return files;
        });
    }

    /**
     * The checks of the trace, in the order of the list, each with its outcomes or why it has none; then the outcomes
     * of the checks that the list no longer holds.
     */
    private List<GqlCheckOutcome> checksOf(ItemRecord item, List<ItemRecord> items,
                                                  List<OutcomeRecord> outcomes, List<CheckTrace.Traced> trace,
                                                  Map<String, String> types) {
        Map<String, List<OutcomeRecord>> recorded = new LinkedHashMap<>();
        for (OutcomeRecord outcome : outcomes) {
            if (outcome.itemName().equals(item.name())) {
                recorded.computeIfAbsent(outcome.checkName(), name -> new ArrayList<>()).add(outcome);
            }
        }
        List<GqlCheckOutcome> checks = new ArrayList<>();
        for (CheckTrace.Traced traced : trace) {
            List<OutcomeRecord> own = recorded.remove(traced.checkName());
            String type = types.get(traced.checkName());
            if (own == null && traced.status() == CheckTrace.Status.RECORDED) {
                checks.add(shared(item, items, outcomes, traced.checkName(), type));
            } else if (own == null) {
                checks.add(new GqlCheckOutcome(traced.checkName(), type, GqlCheckStatus.of(traced.status())));
            } else {
                own.forEach(outcome -> checks.add(new GqlCheckOutcome(outcome, type)));
            }
        }
        recorded.values().forEach(rest -> rest.forEach(outcome ->
                checks.add(new GqlCheckOutcome(outcome, types.get(outcome.checkName())))));
        return checks;
    }

    /**
     * The outcome that a file of the same content shares with this one: the run writes it one item at a time, so a read
     * between two writes, or after a failed one, finds it on another item. A file of the same name and type comes
     * first, as a check of the metadata keys its outcome on them.
     */
    private GqlCheckOutcome shared(ItemRecord item, List<ItemRecord> items, List<OutcomeRecord> outcomes,
                                          String checkName, String type) {
        OutcomeRecord found = null;
        for (OutcomeRecord outcome : outcomes) {
            if (outcome.checkName().equals(checkName) && outcome.sha256().equals(item.sha256())) {
                if (sameNameAndType(item, items, outcome.itemName())) {
                    return new GqlCheckOutcome(outcome, type);
                }
                found = found == null ? outcome : found;
            }
        }
        if (found != null) {
            return new GqlCheckOutcome(found, type);
        }
        site.recordNotFound(held, item.name(), checkName);
        return new GqlCheckOutcome(checkName, type, GqlCheckStatus.UNKNOWN);
    }

    private static boolean sameNameAndType(ItemRecord item, List<ItemRecord> items, String itemName) {
        return items.stream().anyMatch(other -> other.name().equals(itemName)
                && Objects.equals(other.fileName(), item.fileName())
                && Objects.equals(other.mimeType(), item.mimeType()));
    }

    @GraphQLField
    @GraphQLDescription("The public values; null unless the form shows them (showValues). Never a sensitive value")
    public List<@GraphQLNonNull GqlValue> getPublicValues() {
        // null, not empty: the form does not show its values, which differs from a form whose values were deleted
        List<GqlValue> values = null;
        if (site.form(held.formId()).showValues()) {
            values = new ArrayList<>();
            for (Map.Entry<String, List<String>> field : site.details(held.path()).publicValues().entrySet()) {
                values.add(new GqlValue(field.getKey(), field.getValue()));
            }
        }
        return values;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("The audit records, oldest first")
    public List<@GraphQLNonNull GqlAuditRecord> getAudit() {
        return site.details(held.path()).audit().stream().map(GqlAuditRecord::new).toList();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("The operations that the state and the decision allow")
    public List<@GraphQLNonNull GqlOperation> getAllowedOperations() {
        DecisionRecord decision = site.details(held.path()).decision();
        return site.guarded("read the operations", () -> QuarantineOperations.allowedOperations(
                HeldState.fromValue(held.state()), decision == null ? null : decision.reason()).stream()
                .map(GqlOperation::of).toList());
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("The file access of the form of the held submission: the value of the platform, lowered by the "
            + "site settings and the quarantine policy of the form")
    public GqlFileAccess getFileAccess() {
        return site.formFileAccess(held.formId());
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("True when the file access of the form is DOWNLOAD, the user holds formidableQuarantineFileAccess "
            + "next to formidableQuarantineManage on the site or is a server administrator, and the held submission is "
            + "in NEEDS_REVIEW: the files whose bytes are present can then be downloaded")
    public boolean isCanAccessFiles() {
        return HeldStates.NEEDS_REVIEW.equals(held.state())
                && site.formFileAccess(held.formId()) == GqlFileAccess.DOWNLOAD && site.mayAccessFiles();
    }

    private static String instant(Instant at) {
        return at == null ? null : at.toString();
    }
}
