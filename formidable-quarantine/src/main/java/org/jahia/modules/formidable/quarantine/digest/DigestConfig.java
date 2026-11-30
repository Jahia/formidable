package org.jahia.modules.formidable.quarantine.digest;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

/** The settings of the review digest, PID {@value ReviewDigestSender#PID}. */
@ObjectClassDefinition(name = "Formidable quarantine - review digest",
        description = "The e-mail that tells the managers of a site that submissions entered review.")
public @interface DigestConfig {

    @AttributeDefinition(description = "The scheme and host of the server in the link to the manager screen, such as "
            + "https://cms.example.com, with no path: the link adds the context path. Empty: https:// and the server "
            + "name of the site.")
    String serverUrl() default "";

    @AttributeDefinition(description = "The most submissions that one digest lists. It names how many more there are. "
            + "At least 1.")
    int maxEntries() default ReviewDigestSender.DEFAULT_MAX_ENTRIES;
}
