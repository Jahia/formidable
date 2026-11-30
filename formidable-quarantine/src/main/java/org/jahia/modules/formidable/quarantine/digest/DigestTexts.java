package org.jahia.modules.formidable.quarantine.digest;

import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.MissingResourceException;
import java.util.ResourceBundle;

/** The texts of the digest, from the resource bundle of the module. */
@FunctionalInterface
public interface DigestTexts {

    /** The resource bundle of the module, as the class loader of the module reads it. */
    String BUNDLE = "resources.formidable-quarantine";

    /**
     * @return the text of the key in the language, else in the default text of the module, else the key itself, which
     *         the module logs at WARN
     */
    String text(String key, Locale language);

    /** The resource bundle of the module, with no fallback to the default locale of the JVM. */
    static DigestTexts ofTheModule() {
        ResourceBundle.Control control = ResourceBundle.Control.getNoFallbackControl(
                ResourceBundle.Control.FORMAT_PROPERTIES);
        return (key, language) -> {
            try {
                return ResourceBundle.getBundle(BUNDLE, language, DigestTexts.class.getClassLoader(), control)
                        .getString(key);
            } catch (MissingResourceException e) {
                LoggerFactory.getLogger(DigestTexts.class).warn("Review digest: the bundle {} has no text for {}, "
                        + "the key stands in", BUNDLE, key);
                return key;
            }
        };
    }
}
