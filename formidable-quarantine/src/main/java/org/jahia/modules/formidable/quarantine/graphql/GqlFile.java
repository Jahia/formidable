package org.jahia.modules.formidable.quarantine.graphql;

import graphql.annotations.annotationTypes.GraphQLDescription;
import graphql.annotations.annotationTypes.GraphQLField;
import graphql.annotations.annotationTypes.GraphQLName;
import graphql.annotations.annotationTypes.GraphQLNonNull;
import org.jahia.modules.formidable.quarantine.store.ItemRecord;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

@GraphQLName("FmdbqFile")
@GraphQLDescription("One file of a held submission, and each check for it: never a byte")
public class GqlFile {

    private final ItemRecord item;
    /** Read at the field alone: the trace calls the qualifiers, which a list of submissions does not need. */
    private final Supplier<List<GqlCheckOutcome>> checks;
    private final BooleanSupplier checksListed;

    GqlFile(ItemRecord item, Supplier<List<GqlCheckOutcome>> checks, BooleanSupplier checksListed) {
        this.item = item;
        this.checks = checks;
        this.checksListed = checksListed;
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("The name of the item, item0 for the first file")
    public String getItem() {
        return item.name();
    }

    @GraphQLField
    @GraphQLDescription("The file field of the upload")
    public String getFieldName() {
        return item.fieldName();
    }

    @GraphQLField
    @GraphQLDescription("The sanitized original name of the file")
    public String getName() {
        return item.fileName();
    }

    @GraphQLField
    @GraphQLDescription("The detected MIME type")
    public String getMimeType() {
        return item.mimeType();
    }

    @GraphQLField
    @GraphQLDescription("The number of bytes at intake")
    public int getSize() {
        // the engine bounds an upload far below 2 GiB
        return (int) Math.min(item.size(), Integer.MAX_VALUE);
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("The SHA-256 computed at intake, lower-case hexadecimal")
    public String getSha256() {
        return item.sha256();
    }

    @GraphQLField
    @GraphQLDescription("False once the bytes were deleted")
    public boolean isBytesPresent() {
        return item.binaryPresent();
    }

    @GraphQLField
    @GraphQLNonNull
    @GraphQLDescription("Each check of the list of the form, in its order, with its outcome or why it has none; then the "
            + "outcome of each check that the list no longer holds")
    public List<@GraphQLNonNull GqlCheckOutcome> getChecks() {
        return List.copyOf(checks.get());
    }

    @GraphQLField
    @GraphQLDescription("False when the list of checks of the form could not be read, or the form is gone: the checks "
            + "are then the recorded outcomes alone")
    public boolean isChecksListed() {
        return checksListed.getAsBoolean();
    }
}
