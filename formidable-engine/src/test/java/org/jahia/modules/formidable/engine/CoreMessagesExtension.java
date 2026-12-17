package org.jahia.modules.formidable.engine;

import org.jahia.utils.i18n.Messages;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.MockMakers;

import java.util.Locale;
import java.util.MissingResourceException;
import java.util.ResourceBundle;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.withSettings;

/**
 * Answers core's {@code Messages.get(bundle, key, locale, default)} from the test classpath, the way core does on a
 * default platform: the module's own bundle, no fallback to the JVM locale. Core's lookup needs a running Jahia.
 *
 * <p>This stub encodes core's contract, so a change to that contract shows only on a running Jahia: core answers
 * the bundle's string, or the default when the bundle or the key is missing, and never {@code null} for a non-null
 * default.</p>
 */
public final class CoreMessagesExtension implements BeforeEachCallback, AfterEachCallback {

    private static final ExtensionContext.Namespace NAMESPACE = ExtensionContext.Namespace.create(CoreMessagesExtension.class);

    @Override
    public void beforeEach(ExtensionContext context) {
        // inline for this mock alone: the module keeps the subclass mock maker, which cannot mock a static method
        MockedStatic<Messages> messages = mockStatic(Messages.class, withSettings().mockMaker(MockMakers.INLINE));
        messages.when(() -> Messages.get(anyString(), anyString(), any(Locale.class), any()))
                .thenAnswer(call -> lookup(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3)));
        context.getStore(NAMESPACE).put(Messages.class, messages);
    }

    @Override
    public void afterEach(ExtensionContext context) {
        MockedStatic<?> messages = context.getStore(NAMESPACE).remove(Messages.class, MockedStatic.class);
        if (messages != null) {
            messages.close();
        }
    }

    private static String lookup(String bundle, String key, Locale locale, String defaultValue) {
        try {
            return ResourceBundle.getBundle(bundle, locale, CoreMessagesExtension.class.getClassLoader(),
                    ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES)).getString(key);
        } catch (MissingResourceException e) {
            return defaultValue;
        }
    }
}
