package org.jahia.modules.formidable.quarantine.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLName;
import org.jahia.modules.formidable.quarantine.chain.CheckTrace;

/** Where one check stands for one file, as the GraphQL API names it: the names of {@link CheckTrace.Status}. */
@GraphQLName("FmdbqCheckStatus")
@GraphQLDescription("Where one check of the list stands for one file: RECORDED when it has an outcome; otherwise why it "
        + "has none")
public enum GqlCheckStatus {
    @GraphQLDescription("The check recorded an outcome for the file")
    RECORDED,
    @GraphQLDescription("The check does not apply to the file")
    NOT_APPLICABLE,
    @GraphQLDescription("An earlier check has not passed the file, so the chain hands this check nothing")
    AFTER_STOP,
    @GraphQLDescription("Every earlier check passed the file, and the run calls no check of the submission any more")
    NOT_RUN,
    @GraphQLDescription("Every earlier check passed the file, and the run has not called this check yet")
    WAITING,
    @GraphQLDescription("No service serves the type of the check")
    NO_QUALIFIER,
    @GraphQLDescription("The status cannot be told: the service of the check could not say whether it applies, or "
            + "the recorded outcome was not found. The log of the server names the check")
    UNKNOWN;

    static GqlCheckStatus of(CheckTrace.Status status) {
        return valueOf(status.name());
    }
}
