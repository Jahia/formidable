package org.jahia.test.modules.formidable.samples.actions.form;

import org.jahia.modules.formidable.engine.api.ContextualFormAction;
import org.jahia.modules.formidable.engine.api.FormAction;
import org.jahia.modules.formidable.engine.api.FormActionContext;
import org.jahia.modules.formidable.engine.api.FormActionException;
import org.jahia.modules.formidable.engine.api.FormActionResult;
import org.jahia.modules.formidable.engine.api.VisitorFieldMessage;
import org.jahia.utils.i18n.Messages;
import org.osgi.service.component.annotations.Component;

import java.util.List;
import java.util.Locale;

/**
 * A contextual action that refuses a submission and tells the visitor why (docs/extension/how-to-create-form-action.md,
 * "Tell the visitor why"), the shape a sign-in or a CRM check copies. Its texts come from this module's bundle through
 * core's {@link Messages}, in the submission's locale.
 *
 * <ul>
 *     <li>A form without a {@code vatNumber} field is refused with the text above the form only, at 429, as a sign-in
 *     or a rate limit answers: no field is named.</li>
 *     <li>A form with one accepts a value that starts with {@code FR}, and refuses any other at 422 with the text above
 *     the form, an error under {@code vatNumber}, a warning under {@code phone}, and an error under {@code ghost}, a
 *     field no form declares, which the engine drops.</li>
 * </ul>
 */
@Component(service = FormAction.class)
public class RefusingFormAction implements ContextualFormAction {

    public static final String NODE_TYPE = "fmdbsample:refusingAction";
    static final String BUNDLE = "resources.formidable-test-module-samples-java";
    static final String VAT_FIELD = "vatNumber";
    static final String PHONE_FIELD = "phone";
    static final String UNKNOWN_FIELD = "ghost";
    static final String ACCEPTED_PREFIX = "FR";

    @Override
    public String getNodeType() {
        return NODE_TYPE;
    }

    @Override
    public FormActionResult execute(FormActionContext context) throws FormActionException {
        Locale locale = context.locale();
        List<String> vat = context.parameters().get(VAT_FIELD);
        if (vat == null) {
            throw FormActionException.refusal(429, "Sample refusal: too many attempts",
                    text(locale, "sample.refusal.tooManyAttempts", "Too many attempts. Try again in a few minutes."));
        }
        if (vat.stream().allMatch(value -> value.startsWith(ACCEPTED_PREFIX))) {
            return FormActionResult.none();
        }
        throw FormActionException.refusal(422, "Sample refusal: the VAT number does not start with " + ACCEPTED_PREFIX,
                text(locale, "sample.refusal.checkFields", "Some details were refused. Check the fields marked below."),
                List.of(VisitorFieldMessage.error(VAT_FIELD, text(locale, "sample.refusal.vatInvalid", "This VAT number is not valid.")),
                        VisitorFieldMessage.warning(PHONE_FIELD, text(locale, "sample.refusal.phoneFormat", "Use the international format.")),
                        VisitorFieldMessage.error(UNKNOWN_FIELD, "Never shown: no form declares this field.")));
    }

    private static String text(Locale locale, String key, String fallback) {
        return Messages.get(BUNDLE, key, locale, fallback);
    }
}
