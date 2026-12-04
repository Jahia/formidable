package org.jahia.modules.formidable.quarantine.digest;

import java.util.Locale;

/**
 * What the digest reads of a site.
 *
 * @param title      the title of the site, content that an editor wrote
 * @param language   the default language of the site, which the subject and the body are written in
 * @param serverName the server name of the site, for the link when no server URL is configured
 */
public record DigestSite(String title, Locale language, String serverName) {
}
