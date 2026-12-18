package org.jahia.modules.formidable.quarantine.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import org.jahia.modules.formidable.quarantine.store.OutcomeRecord;

import java.util.Objects;

@GraphQLName("FmdbqCheckOutcome")
@GraphQLDescription("One check for one file: its last outcome, or why it has none. Never the ticket, never a byte")
public class GqlCheckOutcome {

    private final String name;
    private final OutcomeRecord outcome;
    private final String type;
    private final GqlCheckStatus status;

    /** A check that recorded an outcome for the file. */
    GqlCheckOutcome(OutcomeRecord outcome, String type) {
        this(outcome.checkName(), outcome, type, GqlCheckStatus.RECORDED);
    }

    /** A check of the list that has no outcome for the file, for the reason the status gives. */
    GqlCheckOutcome(String name, String type, GqlCheckStatus status) {
        this(name, null, type, status);
    }

    private GqlCheckOutcome(String name, OutcomeRecord outcome, String type, GqlCheckStatus status) {
        this.name = Objects.requireNonNull(name, "name");
        this.outcome = outcome;
        this.type = type;
        this.status = Objects.requireNonNull(status, "status");
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("The name of the check node in the \"Checks\" list of the form")
    public String getName() {
        return name;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("RECORDED when the check has an outcome for the file; otherwise why it has none")
    public GqlCheckStatus getStatus() {
        return status;
    }

    @GraphQLField
    @GraphQLDescription("The node type of the check; null when the form no longer lists it")
    public String getType() {
        return type;
    }

    @GraphQLField
    @GraphQLDescription("PASS, FAIL, INCONCLUSIVE, PENDING, or FAILED when the check could not answer; null with no "
            + "outcome")
    public String getVerdict() {
        return outcome == null ? null : outcome.outcome();
    }

    @GraphQLField
    @GraphQLDescription("The reason code of the check")
    public String getReasonCode() {
        return outcome == null ? null : outcome.reason();
    }

    @GraphQLField
    @GraphQLDescription("The short text the check gave with its verdict, at most 500 characters; plain text, never "
            + "markup; null when it gave none")
    public String getDetail() {
        return outcome == null ? null : outcome.detail();
    }

    @GraphQLField
    @GraphQLDescription("For FAILED: true when a later attempt may succeed")
    public boolean isRetryable() {
        return outcome != null && outcome.retryable();
    }

    @GraphQLField
    @GraphQLDescription("True when the check answered a ticket that the run polls")
    public boolean isTicketPending() {
        return outcome != null && outcome.ticket() != null;
    }

    @GraphQLField
    @GraphQLDescription("The count of retryable failures in a row")
    public int getAttempts() {
        return outcome == null ? 0 : outcome.attempts();
    }

    @GraphQLField
    @GraphQLDescription("The SHA-256 of the bytes the outcome was given for; null with no outcome")
    public String getSha256() {
        return outcome == null ? null : outcome.sha256();
    }

    @GraphQLField
    @GraphQLDescription("When the outcome was recorded, ISO-8601 in UTC")
    public String getAt() {
        return outcome == null || outcome.at() == null ? null : outcome.at().toString();
    }
}
