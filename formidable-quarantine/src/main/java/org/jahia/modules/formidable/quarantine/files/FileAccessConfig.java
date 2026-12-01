package org.jahia.modules.formidable.quarantine.files;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

/** The settings of the file access of the quarantine, PID {@value FileAccessSettings#PID}. */
@ObjectClassDefinition(name = "Formidable quarantine - file access",
        description = "What a reviewer gets of a held file. A site and a form can lower it, never raise it.")
public @interface FileAccessConfig {

    @AttributeDefinition(description = "none: the metadata and the verdicts alone, no byte leaves the quarantine "
            + "before the release. download: a holder of formidableQuarantineFileAccess and "
            + "formidableQuarantineManage on the site downloads a file of a submission in review. Any other value "
            + "reads as none.")
    String fileAccess() default "none";
}
