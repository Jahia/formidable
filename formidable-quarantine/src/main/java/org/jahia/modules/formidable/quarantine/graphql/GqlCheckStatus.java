package org.jahia.modules.formidable.quarantine.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLName;
import org.jahia.modules.formidable.quarantine.chain.CheckTrace;

/** Where one check stands for one file, as the GraphQL API names it: the names of {@link CheckTrace.Status}. */
@GraphQLName("FmdbqCheckStatus")
@GraphQLDescription("Where one check of the list stands for one file: RECORDED when it has an outcome; otherwise why it "
        + "has none. NOT_APPLICABLE: the check does not apply to the file. AFTER_STOP: an earlier check did not pass "
        + "the file. NOT_RUN: the submission was decided before its turn. WAITING: the run has not called it yet. "
        + "NO_QUALIFIER: no service serves its type. UNKNOWN: its service could not say whether it applies")
public enum GqlCheckStatus {
    RECORDED, NOT_APPLICABLE, AFTER_STOP, NOT_RUN, WAITING, NO_QUALIFIER, UNKNOWN;

    static GqlCheckStatus of(CheckTrace.Status status) {
        return valueOf(status.name());
    }
}
