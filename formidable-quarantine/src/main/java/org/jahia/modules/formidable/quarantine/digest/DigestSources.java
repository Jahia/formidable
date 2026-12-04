package org.jahia.modules.formidable.quarantine.digest;

import javax.jcr.RepositoryException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** What the digest reads of the repository, apart from the quarantine tree. */
public interface DigestSources {

    /** The site and its settings, or empty when the site does not exist. */
    Optional<DigestSite> site(String siteKey) throws RepositoryException;

    /**
     * The e-mail address of each manager of the site, as the profile of the user holds it: each user who holds the
     * site role of a manager on the live site node, directly or through a group. A user whose account is locked, who
     * turned off the e-mail notifications or who has no address is left out. Empty for a site that does not exist.
     */
    List<String> managerAddresses(String siteKey) throws RepositoryException;

    /** The title of a live form of the site in the language, or empty when the form is gone or not of the site. */
    Optional<String> formTitle(String siteKey, String formId, Locale language) throws RepositoryException;
}
