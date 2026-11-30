package org.jahia.modules.formidable.quarantine.digest;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

/** The settings of the review digest, PID {@value ReviewDigestSender#PID}. */
@ObjectClassDefinition(name = "Formidable quarantine - review digest",
        description = "The e-mail that tells the addresses of the site settings that submissions entered review.")
public @interface DigestConfig {

    @AttributeDefinition(description = "The http or https server in the link to the manager screen, such as "
            + "https://cms.example.com, with no user: its path is left out, as the link adds the context path. Empty or "
            + "refused: https:// and "
            + "the server name of the site. Set it behind a proxy, over http or on another port.")
    String serverUrl() default "";

    @AttributeDefinition(description = "The most submissions that one digest lists. It names how many more there are. "
            + "At least 1.")
    int maxEntries() default ReviewDigestSender.DEFAULT_MAX_ENTRIES;
}
