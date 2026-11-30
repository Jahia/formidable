package org.jahia.modules.formidable.quarantine.digest;

import java.util.List;
import java.util.Locale;

/**
 * What the digest reads of a site.
 *
 * @param title      the title of the site, content that an editor wrote
 * @param addresses  the addresses of the review digest, each one as the site settings hold it; empty sends nothing
 * @param language   the default language of the site, which the subject and the body are written in
 * @param serverName the server name of the site, for the link when no server URL is configured
 */
public record DigestSite(String title, List<String> addresses, Locale language, String serverName) {

    public DigestSite {
        addresses = List.copyOf(addresses);
    }
}
