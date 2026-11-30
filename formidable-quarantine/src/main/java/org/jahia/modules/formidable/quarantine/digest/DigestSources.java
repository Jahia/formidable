package org.jahia.modules.formidable.quarantine.digest;

import javax.jcr.RepositoryException;
import java.util.Locale;
import java.util.Optional;

/** What the digest reads of the repository, apart from the quarantine tree. */
public interface DigestSources {

    /** The site and its digest settings, or empty when the site does not exist. */
    Optional<DigestSite> site(String siteKey) throws RepositoryException;

    /** The title of a live form of the site in the language, or empty when the form is gone or not of the site. */
    Optional<String> formTitle(String siteKey, String formId, Locale language) throws RepositoryException;
}
