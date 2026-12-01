package org.jahia.modules.formidable.quarantine.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLName;
import org.jahia.modules.formidable.quarantine.files.FileAccess;

/** What a reviewer gets of a held file, as the GraphQL API names it: the names of {@link FileAccess}. */
@GraphQLName("FmdbqFileAccess")
@GraphQLDescription("What a reviewer gets of a held file: NONE, the metadata and the verdicts alone; DOWNLOAD, a "
        + "download for a user who holds the file permission too")
public enum GqlFileAccess {
    NONE, DOWNLOAD;

    static GqlFileAccess of(FileAccess access) {
        return access == FileAccess.DOWNLOAD ? DOWNLOAD : NONE;
    }
}
