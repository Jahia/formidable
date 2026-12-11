package org.jahia.modules.formidable.formsimport.jahiaforms;

import org.jahia.modules.formidable.engine.api.FmdbNodeType;
import org.jahia.modules.formidable.formsimport.SystemNames;
import org.jahia.modules.formidable.formsimport.model.ImportedAction;
import org.jahia.modules.formidable.formsimport.model.ImportedContainer;
import org.jahia.modules.formidable.formsimport.model.ImportedElement;
import org.jahia.modules.formidable.formsimport.model.ImportedField;
import org.jahia.modules.formidable.formsimport.model.ImportedForm;
import org.jahia.modules.formidable.formsimport.model.ImportNote;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Predicate;

/**
 * Turns a Forms form into the form the import creates (docs/architecture/forms-import.md, "The forms",
 * "The fields", "The labels", "The system names", "The actions"). What Formidable cannot carry is written
 * into the report of the form or of the field, never silently dropped.
 */
public final class FormsFormConverter {

    public static final String SOURCE_SYSTEM = "jahia-forms";
    static final String COUNTRY_SOURCE = "country";
    /** The value a consent stores, and the one option of an accept-terms checkbox without choices. */
    static final String ACCEPTED = "true";
    private static final String SAVE_ACTION_NAME = "save-to-jcr";
    private static final String EMAIL_ACTION_NAME = "email-notification";
    private static final String ACTION = "action";
    private static final String FIELD = "field";
    private static final String RULE = "rule";
    private static final String PROPERTY = "property";
    private static final String TYPE = "type";
    private static final String SETTING = "setting";
    private static final String VALUE = "value";
    private static final String KEPT = "kept";
    /** The Forms accept-terms box (forms-extended-inputs). */
    private static final String ACCEPT_TERMS_KIND = "acceptTermCheckbox";
    private static final String PLAIN_LANGUAGE = "";
    /** The value of {@code showpassword} that draws the eye revealing the password. */
    private static final String SHOW = "show";

    /** The Forms file-type groups a {@code fileValidation} selects, as {@code accept} can say them; {@code all} restricts nothing. */
    private static final Map<String, String> FILE_TYPES = Map.of(
            "image", "image/*", "audio", "audio/*", "video", "video/*", "pdf", "application/pdf", "text", "text/plain");
    private static final String ALL_FILE_TYPES = "all";
    /** The braced text of a terms label, which the accept-terms box rendered as the link to the terms. */
    private static final java.util.regex.Pattern LINK_TEXT = java.util.regex.Pattern.compile("\\{([^}]*)\\}");

    /** The mixin of the jExperience integration that maps a field to a visitor profile property, and its properties. */
    public static final String PROFILE_MAPPING_MIXIN = "fmdbmix:jExperienceProfileMapping";
    static final String PROFILE_PROPERTY = "jExperienceProfileProperty";
    static final String PROFILE_PREFILL = "jExperiencePrefill";
    static final String PROFILE_PREFILL_THEN = "jExperiencePrefillThen";
    private static final String THEN_HIDDEN = "hidden";
    private static final String THEN_READ_ONLY = "readOnly";
    private static final String THEN_EDITABLE = "editable";

    private final Predicate<String> registeredTypes;
    private final Predicate<String> declaredOptionsSources;
    private final Predicate<String> profileMappable;
    private final ImportEnvironment.ProfileFit profileFit;
    private final boolean captchaConfigured;
    private final ImportEnvironment.SitePages sitePages;

    /**
     * @param registeredTypes whether the repository registers a node type: decides the extended inputs
     * @param declaredOptionsSources whether the instance declares an options source by key: decides the country field
     * @param captchaConfigured whether the instance configures a captcha: decides whether a form that displayed
     *                          one gets its captcha, or a line in the report
     */
    public FormsFormConverter(Predicate<String> registeredTypes, Predicate<String> declaredOptionsSources, boolean captchaConfigured) {
        this(ImportEnvironment.of(registeredTypes, declaredOptionsSources, captchaConfigured));
    }

    /** @param environment what the instance offers, which decides what is carried over and what is reported */
    public FormsFormConverter(ImportEnvironment environment) {
        this.registeredTypes = environment.registeredTypes();
        this.declaredOptionsSources = environment.declaredOptionsSources();
        this.profileMappable = environment.profileMappable();
        this.profileFit = environment.profileFit();
        this.captchaConfigured = environment.captchaConfigured();
        this.sitePages = environment.sitePages();
    }

    /** A converter on an instance without a captcha: the forms that displayed one are reported. */
    public FormsFormConverter(Predicate<String> registeredTypes, Predicate<String> declaredOptionsSources) {
        this(registeredTypes, declaredOptionsSources, false);
    }

    /**
     * @param form the form as the export holds it
     * @param results its results entry, or null while the form was never published nor submitted
     */
    public ImportedForm convert(FormsForm form, FormsResults results) {
        SystemNames names = new SystemNames();
        List<ImportNote> report = new ArrayList<>();
        String buildingLang = languageOf(form.buildingLang());
        List<ImportedElement> elements = form.steps().size() == 1
                ? elementsOf(form.steps().get(0), results, buildingLang, names, report)
                : stepsOf(form, results, buildingLang, names, report);
        reportFormSettings(form, report);
        Map<String, String> titles = titlesOf(form, buildingLang);
        List<ImportedAction> actions = actionsOf(form, report);
        FormsRedirects.convert(form, buildingLang, titles.keySet(), sitePages, report).ifPresent(actions::add);
        return new ImportedForm(form.name(), titles, form.buildingLang(), nonBlank(form.afterSubmissionText()),
                buttonLabels(form), form.settings().displaysCaptcha() && captchaConfigured, elements, actions,
                SOURCE_SYSTEM, form.uuid(), results == null ? null : results.uuid(), relativePath(form.path()), report);
    }

    /** The language the names are generated in; the plain language, the site's default, when the source names none. */
    private static String languageOf(String buildingLang) {
        return buildingLang == null || buildingLang.isBlank() ? PLAIN_LANGUAGE : buildingLang;
    }

    /**
     * A form that Forms deleted, known by its results entry alone: one text field per label node, or a
     * select when the label node carries choices.
     */
    public ImportedForm convertFromLabels(FormsResults results) {
        SystemNames names = new SystemNames();
        String buildingLang = languageOf(results.buildingLang());
        List<ImportedElement> fields = new ArrayList<>();
        for (FormsLabel label : results.labels().values()) {
            Map<String, String> titles = FormsLabels.titles(null, label, label.name());
            String name = names.of(titles.get(buildingLang), label.name());
            String type = label.hasChoices() ? FormsFieldTypes.SELECT : FormsFieldTypes.INPUT_TEXT;
            ImportedField.Builder field = ImportedField.builder(name, type, FormsFieldTypes.accepted(type));
            if (label.hasChoices()) {
                field.options(FormsChoices.options(label.choices()));
            }
            fields.add(field.titles(titles).source(label.fieldId(), label.name(), null).build());
        }
        String parentName = results.parentFormName();
        Map<String, String> titles = results.titles().values().stream().anyMatch(t -> t != null && !t.isBlank())
                ? nonBlank(results.titles()) : Map.of(buildingLang, results.name());
        return new ImportedForm(results.name(), titles, results.buildingLang(), Map.of(), Map.of(), false, fields,
                List.of(), SOURCE_SYSTEM, null, results.uuid(), parentName == null ? null : FormsExport.FORMS_NODE + "/" + parentName,
                List.of(ImportNote.info("form.fromLabels")));
    }

    private List<ImportedElement> stepsOf(FormsForm form, FormsResults results, String buildingLang, SystemNames names,
                                         List<ImportNote> report) {
        List<ImportedElement> steps = new ArrayList<>();
        for (FormsStep step : form.steps()) {
            String name = names.reserve(step.name());
            steps.add(new ImportedContainer(name, ImportedContainer.STEP, nonBlank(step.titles()),
                    elementsOf(step, results, buildingLang, names, report)));
        }
        return steps;
    }

    /**
     * The fields of a step, the ones between a fieldset start and its end wrapped in a fieldset; a matrix, a
     * fieldset itself, never under one ({@link StepLayout}). The confirmation of a password is left out.
     */
    private List<ImportedElement> elementsOf(FormsStep step, FormsResults results, String buildingLang,
                                            SystemNames names, List<ImportNote> report) {
        Map<String, String> confirmations = passwordConfirmations(step);
        StepLayout layout = new StepLayout(names, buildingLang, report);
        for (FormsField definition : step.fields()) {
            String kind = definition.kind();
            if (FormsFieldTypes.isFieldsetStart(kind)) {
                layout.openFieldset(definition);
            } else if (FormsFieldTypes.isFieldsetEnd(kind)) {
                layout.closeFieldset();
            } else if (confirmations.containsKey(definition.name())) {
                report.add(ImportNote.info("form.passwordConfirmationDropped", FIELD, definition.name(),
                        "password", confirmations.get(definition.name())));
            } else if (!FormsFieldTypes.isButton(kind)) {
                if (laysOutAsMatrix(definition, buildingLang)) {
                    // before the matrix takes its name: a fieldset that holds nothing yet gives its own back. A matrix
                    // that falls back on a text area is a plain field and leaves the fieldset whole
                    layout.suspend();
                }
                elementOf(definition, results, buildingLang, names, report).ifPresent(layout::add);
            }
        }
        return layout.finish();
    }

    /**
     * The passwords that confirm an earlier password of the step, by node name, each with the name of the one it
     * confirms: an equal-to rule names it. Formidable has no confirm-password field, and no action compares the two
     * values, so the confirmation is not recreated (docs/architecture/forms-import.md, "The fields"). Forms looks the
     * target up in the current step only, and passes when it is not there, so a rule that names a password of
     * another step confirms nothing. An equal-to rule that names any other field is reported as a rule not carried over.
     */
    private static Map<String, String> passwordConfirmations(FormsStep step) {
        List<String> passwords = new ArrayList<>();
        Map<String, String> confirmations = new HashMap<>();
        for (FormsField definition : step.fields()) {
            if (!FormsFieldTypes.KIND_PASSWORD.equals(definition.kind())) {
                continue;
            }
            String confirmed = definition.validation(FormsValidation.EQUAL_TO)
                    .map(rule -> plain(rule, FormsOptionNames.EQUAL_TO_FIELD))
                    .map(String::trim)
                    .filter(passwords::contains)
                    .orElse(null);
            if (confirmed != null) {
                confirmations.put(definition.name(), confirmed);
            } else {
                passwords.add(definition.name());
            }
        }
        return confirmations;
    }

    /**
     * The elements of a step as they are laid out. The fields between a fieldset start and its end go under a
     * fieldset, one at a time: a start while one is open ends it, as Forms does ({@code Form.normalizeFieldsetsHelper}
     * of forms-core), since {@code fmdb:fieldset} accepts fields and content only, never a fieldset. A matrix is a
     * fieldset itself, so the fieldset open around it closes before it, and opens again, under a new name and the
     * same title, for the next field it holds: the fieldset of Forms is split in two around the matrix, and a
     * matrix at its end leaves no empty half (docs/architecture/forms-import.md, "A matrix"). A Forms fieldset
     * that held a matrix alone leaves nothing to write: its title is lost, and the form report says so.
     */
    private static final class StepLayout {
        private final SystemNames names;
        private final String buildingLang;
        private final List<ImportNote> report;
        /** The last matrix laid out, which a fieldset left with nothing else to hold names in the report. */
        private ImportedContainer lastMatrix;
        private final List<ImportedElement> top = new ArrayList<>();
        private final Deque<Fieldset> open = new ArrayDeque<>();
        /** The fieldsets closed before a matrix, outermost first, to open again for the next field; none while any is open. */
        private final List<Fieldset> suspended = new ArrayList<>();

        StepLayout(SystemNames names, String buildingLang, List<ImportNote> report) {
            this.names = names;
            this.buildingLang = buildingLang;
            this.report = report;
        }

        void openFieldset(FormsField definition) {
            // a fieldset left by a matrix ends here, with nothing after the matrix: never written empty
            dropAllSuspended();
            while (!open.isEmpty()) {
                closeFieldset();
            }
            Map<String, String> titles = FormsLabels.titles(definition, null, definition.name());
            open.push(new Fieldset(names.of(titles.get(buildingLang), definition.name()), titles));
        }

        void closeFieldset() {
            if (!suspended.isEmpty()) {
                // the innermost fieldset ends while suspended: nothing followed the matrix, nothing to open again
                dropSuspended(suspended.remove(suspended.size() - 1));
            } else if (!open.isEmpty()) {
                Fieldset closed = open.pop();
                target().add(closed.toContainer());
            }
        }

        void add(ImportedElement element) {
            if (element instanceof ImportedContainer container && ImportedContainer.MATRIX_VIEW.equals(container.view())) {
                suspend();
                top.add(element);
                lastMatrix = container;
                return;
            }
            reopen();
            target().add(element);
        }

        /** What the step holds, every fieldset still open closed. */
        List<ImportedElement> finish() {
            dropAllSuspended();
            while (!open.isEmpty()) {
                closeFieldset();
            }
            return top;
        }

        /**
         * Closes every open fieldset, innermost first, and keeps them, outermost first, to open again; one
         * that holds nothing yet is not written empty, and gives its name back until it opens again.
         */
        private void suspend() {
            while (!open.isEmpty()) {
                Fieldset closed = open.pop();
                if (closed.children.isEmpty()) {
                    names.release(closed.name);
                } else {
                    target().add(closed.toContainer());
                }
                suspended.add(0, closed);
            }
        }

        private void reopen() {
            for (Fieldset fieldset : suspended) {
                // written with its fields: a second half, under a new name; still empty: the same fieldset, its name taken again
                boolean continued = fieldset.continued || !fieldset.children.isEmpty();
                open.push(new Fieldset(names.of(fieldset.titles.get(buildingLang), fieldset.name), fieldset.titles, continued));
            }
            suspended.clear();
        }

        private void dropAllSuspended() {
            suspended.forEach(this::dropSuspended);
            suspended.clear();
        }

        /** A suspended fieldset no field followed: a second half has nothing to lose, a fieldset never written loses its title, which is said. */
        private void dropSuspended(Fieldset fieldset) {
            if (fieldset.children.isEmpty() && !fieldset.continued && lastMatrix != null) {
                report.add(ImportNote.action("form.fieldsetAroundMatrix",
                        "fieldset", fieldset.titles.getOrDefault(buildingLang, fieldset.name),
                        "matrix", lastMatrix.titles().getOrDefault(buildingLang, lastMatrix.name())));
            }
        }

        private List<ImportedElement> target() {
            return open.isEmpty() ? top : open.peek().children;
        }
    }

    /** A matrix becomes a fieldset of one field per row; any other definition a field, or nothing. */
    private Optional<ImportedElement> elementOf(FormsField definition, FormsResults results, String buildingLang,
                                                SystemNames names, List<ImportNote> report) {
        if (FormsFieldTypes.isMatrix(definition.kind())) {
            Optional<ImportedElement> matrix = matrixOf(definition, results, buildingLang, names).map(ImportedElement.class::cast);
            if (matrix.isPresent()) {
                return matrix;
            }
        }
        return fieldOf(definition, results, buildingLang, names, report).map(ImportedElement.class::cast);
    }

    /**
     * A radios or checkboxes matrix as a fieldset rendered with the Matrix view, one radio or checkbox field
     * per row, the columns as the options of every row, the help text of the matrix on the fieldset
     * (docs/architecture/forms-import.md, "A matrix"). Each row field remembers the matrix and its row key as
     * its source, which ties the answers of the row to it. Empty when the matrix has no visible row or no
     * column, which leaves it to the text area fallback.
     */
    private Optional<ImportedContainer> matrixOf(FormsField definition, FormsResults results, String buildingLang, SystemNames names) {
        if (!laysOutAsMatrix(definition, buildingLang)) {
            return Optional.empty();
        }
        Map<String, List<FormsChoices.Choice>> rows = rowsOf(definition);
        Map<String, List<FormsChoices.Choice>> columns = columnsOf(definition);
        List<FormsChoices.Choice> questions = inLanguage(rows, buildingLang);
        Map<String, String> titles = FormsLabels.titles(definition, labelOf(results, definition), definition.name());
        String rowType = FormsFieldTypes.matrixRowType(definition.kind());
        Map<String, List<String>> options = new LinkedHashMap<>();
        columns.forEach((language, choices) -> options.put(language,
                choices.stream().map(choice -> FormsChoices.option(choice.key(), choice.label())).toList()));
        MatrixRules rules = MatrixRules.of(definition, rowType);
        List<ImportedElement> fields = new ArrayList<>();
        for (FormsChoices.Choice question : questions) {
            Map<String, String> rowTitles = rowTitles(rows, question);
            ImportedField.Builder field = ImportedField
                    .builder(names.of(rowTitles.get(buildingLang), definition.name() + "-" + question.key()), rowType, FormsFieldTypes.accepted(rowType))
                    .titles(rowTitles)
                    .source(FormsFieldTypes.matrixRow(definition.uuid(), question.key()),
                            FormsFieldTypes.matrixRow(definition.name(), question.key()), definition.type())
                    .options(options)
                    .report(ImportNote.info("field.matrixRow", "kind", definition.kind()));
            rules.applyTo(field, fields.isEmpty());
            fields.add(field.build());
        }
        // the help text of the matrix is the fieldset's, under its legend
        Map<String, String> helpText = valuesOf(definition.option(FormsOptionNames.HELP_TEXT));
        return Optional.of(new ImportedContainer(names.of(titles.get(buildingLang), definition.name()), ImportedContainer.FIELDSET,
                titles, fields, ImportedContainer.MATRIX_VIEW,
                helpText.isEmpty() ? Map.of() : Map.of(FormsFieldTypes.HELP_TEXT, helpText)));
    }

    /**
     * The rules of a matrix, read once for all its rows. A matrix knows two rules of its own and no other
     * ({@code supportedValidationTypes "matrix"} of its definition): every row answered becomes the required
     * rule of each row field, with its message; at least one row answered has no Formidable equivalent. What
     * is not carried, its conditional logic included, is said once, on the first row, not once per row.
     */
    private record MatrixRules(FormsValidation everyRow, List<ImportNote> notes) {

        static MatrixRules of(FormsField definition, String rowType) {
            FormsValidation everyRow = null;
            List<ImportNote> notes = new ArrayList<>();
            for (FormsValidation rule : definition.validations()) {
                if (FormsValidation.MATRIX_REQUIRED_ROWS.equals(rule.type())) {
                    everyRow = rule;
                } else if (FormsValidation.MATRIX_REQUIRED.equals(rule.type())) {
                    notes.add(ImportNote.action("field.matrixAnyRow"));
                } else {
                    notes.add(ImportNote.action("field.rule", RULE, rule.type(), TYPE, rowType));
                }
            }
            if (definition.hasLogic()) {
                notes.add(ImportNote.action("field.logic"));
            }
            return new MatrixRules(everyRow, notes);
        }

        void applyTo(ImportedField.Builder field, boolean firstRow) {
            if (everyRow != null) {
                field.required(true);
                message(field, everyRow, FormsFieldTypes.MSG_VALUE_MISSING);
            }
            if (firstRow) {
                notes.forEach(field::report);
            }
        }
    }

    /**
     * Whether a definition becomes a fieldset laid out as a matrix: a matrix with a visible row and a column in
     * the building language (else in the first language that has some). Any other, a matrix falling back on its
     * text area included, is a plain field.
     */
    private static boolean laysOutAsMatrix(FormsField definition, String buildingLang) {
        return FormsFieldTypes.isMatrix(definition.kind())
                && !inLanguage(rowsOf(definition), buildingLang).isEmpty()
                && !inLanguage(columnsOf(definition), buildingLang).isEmpty();
    }

    private static Map<String, List<FormsChoices.Choice>> rowsOf(FormsField definition) {
        return FormsChoices.choices(valuesOf(definition.option(FormsOptionNames.ROWS)));
    }

    private static Map<String, List<FormsChoices.Choice>> columnsOf(FormsField definition) {
        return FormsChoices.choices(valuesOf(definition.option(FormsOptionNames.COLUMNS)));
    }

    /** The choices in the building language, else in the first language that has any. */
    private static List<FormsChoices.Choice> inLanguage(Map<String, List<FormsChoices.Choice>> byLanguage, String language) {
        List<FormsChoices.Choice> choices = byLanguage.get(language);
        return choices != null ? choices : byLanguage.values().stream().findFirst().orElse(List.of());
    }

    /** The label of a row per language, the row found by its key; the key itself where a language has no label. */
    private static Map<String, String> rowTitles(Map<String, List<FormsChoices.Choice>> rows, FormsChoices.Choice question) {
        Map<String, String> titles = new LinkedHashMap<>();
        rows.forEach((language, choices) -> titles.put(language, choices.stream()
                .filter(choice -> choice.key().equals(question.key()))
                .map(FormsChoices.Choice::label)
                .filter(label -> label != null && !label.isBlank())
                .findFirst()
                .orElse(question.key())));
        return titles;
    }

    private Optional<ImportedField> fieldOf(FormsField definition, FormsResults results, String buildingLang,
                                           SystemNames names, List<ImportNote> report) {
        FormsFieldTypes.Mapping mapping = FormsFieldTypes.of(definition, registeredTypes);
        if (mapping == null) {
            report.add(notRecreated(definition));
            return Optional.empty();
        }
        FormsLabel label = labelOf(results, definition);
        Map<String, String> titles = FormsLabels.titles(definition, label, definition.name());
        ImportedField.Builder field = ImportedField
                .builder(names.of(titles.get(buildingLang), definition.name()), mapping.nodeType(), mapping.accepted())
                .titles(titles)
                .source(definition.uuid(), definition.name(), definition.type());
        if (mapping.note() != null) {
            field.report(mapping.note());
        }
        fillCommon(field, definition, label, mapping);
        fillRules(field, definition, mapping);
        fillByKind(field, definition, label, titles, buildingLang, mapping);
        return Optional.of(field.build());
    }

    private void fillCommon(ImportedField.Builder field, FormsField definition, FormsLabel label, FormsFieldTypes.Mapping mapping) {
        // a select has no placeholder, but shows its empty option's label where a placeholder would stand
        String placeholderSlot = mapping.is(FormsFieldTypes.SELECT) ? FormsFieldTypes.OPTIONS_EMPTY_LABEL : FormsFieldTypes.PLACEHOLDER;
        field.i18nProperty(placeholderSlot, valuesOf(definition.option(FormsOptionNames.PLACEHOLDER)));
        field.i18nProperty(FormsFieldTypes.HELP_TEXT, valuesOf(definition.option(FormsOptionNames.HELP_TEXT)));
        fillPrefills(field, definition, label, mapping);
        if (definition.hasLogic()) {
            field.report(ImportNote.action("field.logic"));
        }
    }

    /**
     * A prefill from the visitor profile becomes the mapping of the field to that profile property, with the
     * prefill switch on and what follows the write as Forms had it, when the jExperience integration is installed
     * and reaches the field type; a field takes one mapping, the first prefill of the kind. Any other prefill, or
     * one the integration cannot take, is reported.
     */
    private void fillPrefills(ImportedField.Builder field, FormsField definition, FormsLabel label, FormsFieldTypes.Mapping mapping) {
        boolean mapped = false;
        for (FormsPrefill prefill : definition.prefills()) {
            PrefillDecision decision = decide(prefill, definition, label, mapping, mapped);
            if (decision.refusal() == null) {
                carry(field, prefill);
                mapped = true;
                if (decision.unchecked()) {
                    field.report(ImportNote.action("field.profileUnchecked", PROPERTY, prefill.profileProperty()));
                }
            } else {
                field.report(decision.refusal());
            }
        }
    }

    /**
     * Whether a prefill is carried over: the refusal to report instead, or none when the field takes it, and
     * whether the profile server could not be asked whether it declares the property.
     */
    private record PrefillDecision(ImportNote refusal, boolean unchecked) {
        static final PrefillDecision CARRIED = new PrefillDecision(null, false);
    }

    /**
     * A prefill is carried over when it comes from the visitor profile, the field is not mapped yet, the jExperience
     * integration is installed and reaches the type, and the profile server of the site declares the property with a
     * type the field holds: a mapping to any other property would be skipped when the mapping rule of the form is built.
     */
    private PrefillDecision decide(FormsPrefill prefill, FormsField definition, FormsLabel label, FormsFieldTypes.Mapping mapping, boolean mapped) {
        if (!prefill.isProfileMapping()) {
            return refused(ImportNote.action("field.prefillOther", "prefill", prefill.type()));
        }
        String property = prefill.profileProperty();
        if (mapped) {
            return refused(ImportNote.action("field.prefillAlreadyMapped", PROPERTY, property));
        }
        if (!registeredTypes.test(PROFILE_MAPPING_MIXIN)) {
            return refused(ImportNote.action("field.prefillNoIntegration", PROPERTY, property));
        }
        if (!profileMappable.test(mapping.nodeType())) {
            return refused(ImportNote.action("field.prefillNotMappable", PROPERTY, property, TYPE, mapping.nodeType()));
        }
        // the cardinality the mapping rule reads off the created field: a select made from a Forms multiple select
        // holds several values, a checkbox one value when it has a single option
        boolean multiple = FormsFieldTypes.isMultipleChoice(definition.kind()) && mapping.is(FormsFieldTypes.SELECT);
        OptionalInt choices = mapping.is(FormsFieldTypes.CHECKBOX) ? choiceCount(definition, label) : OptionalInt.empty();
        return switch (profileFit.fit(mapping.nodeType(), multiple, choices, property)) {
            case UNKNOWN -> refused(ImportNote.action("field.prefillUnknownProperty", PROPERTY, property));
            case INCOMPATIBLE -> refused(ImportNote.action("field.prefillIncompatible", PROPERTY, property, TYPE, mapping.nodeType()));
            case UNAVAILABLE -> new PrefillDecision(null, true);
            case FITS -> PrefillDecision.CARRIED;
        };
    }

    /** The number of options the created checkbox gets, in the first language that has some; one for an accept-terms box. */
    private static OptionalInt choiceCount(FormsField definition, FormsLabel label) {
        Map<String, List<String>> options = optionsOf(definition, label);
        if (options.isEmpty()) {
            return ACCEPT_TERMS_KIND.equals(definition.kind()) ? OptionalInt.of(1) : OptionalInt.empty();
        }
        return OptionalInt.of(options.values().iterator().next().size());
    }

    private static PrefillDecision refused(ImportNote note) {
        return new PrefillDecision(note, false);
    }

    /** The mapping of the field to the profile property, with the prefill and what follows it as Forms had them. */
    private static void carry(ImportedField.Builder field, FormsPrefill prefill) {
        field.extension(PROFILE_MAPPING_MIXIN, PROFILE_PROPERTY, prefill.profileProperty());
        field.extension(PROFILE_MAPPING_MIXIN, PROFILE_PREFILL, String.valueOf(prefill.prefills()));
        String then = thenOf(prefill);
        if (prefill.prefills()) {
            field.extension(PROFILE_MAPPING_MIXIN, PROFILE_PREFILL_THEN, then);
        }
        field.report(prefill.prefills()
                ? ImportNote.info("field.profilePrefilled", PROPERTY, prefill.profileProperty(), "after", then)
                : ImportNote.info("field.profileMapped", PROPERTY, prefill.profileProperty()));
    }

    /** What follows the write of the profile's value, as Forms had it: hidden first, then read-only, else editable. */
    private static String thenOf(FormsPrefill prefill) {
        if (prefill.hideAfterPrefill()) {
            return THEN_HIDDEN;
        }
        return prefill.readOnlyAfterPrefill() ? THEN_READ_ONLY : THEN_EDITABLE;
    }

    private static void fillRules(ImportedField.Builder field, FormsField definition, FormsFieldTypes.Mapping mapping) {
        for (FormsValidation rule : definition.validations()) {
            if (!carried(field, rule, mapping)) {
                field.report(ImportNote.action("field.rule", RULE, rule.type(), TYPE, mapping.nodeType()));
            }
        }
    }

    /** Writes the settings and the message of a rule the Formidable field can carry; false when it cannot. */
    private static boolean carried(ImportedField.Builder field, FormsValidation rule, FormsFieldTypes.Mapping mapping) {
        switch (rule.type()) {
            case FormsValidation.REQUIRED -> {
                field.required(true);
                message(field, rule, FormsFieldTypes.MSG_VALUE_MISSING);
            }
            case FormsValidation.EMAIL -> {
                if (!mapping.is(FormsFieldTypes.INPUT_EMAIL)) {
                    return false;
                }
                message(field, rule, FormsFieldTypes.MSG_TYPE_MISMATCH);
            }
            case FormsValidation.RANGE_LENGTH -> {
                if (!field.accepts(FormsFieldTypes.MIN_LENGTH)) {
                    return false;
                }
                bounds(field, rule, mapping, FormsFieldTypes.MIN_LENGTH, FormsOptionNames.RANGE_LENGTH_MIN,
                        FormsFieldTypes.MAX_LENGTH, FormsOptionNames.RANGE_LENGTH_MAX);
                message(field, rule, FormsFieldTypes.MSG_TOO_SHORT, FormsFieldTypes.MSG_TOO_LONG);
            }
            case FormsValidation.RANGE -> {
                if (!field.accepts(FormsFieldTypes.MIN_VALUE)) {
                    return false;
                }
                bounds(field, rule, mapping, FormsFieldTypes.MIN_VALUE, FormsOptionNames.MIN,
                        FormsFieldTypes.MAX_VALUE, FormsOptionNames.MAX);
                message(field, rule, FormsFieldTypes.MSG_RANGE_UNDERFLOW, FormsFieldTypes.MSG_RANGE_OVERFLOW);
            }
            case FormsValidation.REGEX -> {
                if (!field.accepts(FormsFieldTypes.PATTERN)) {
                    return false;
                }
                field.property(FormsFieldTypes.PATTERN, plain(rule, FormsOptionNames.REGEX));
                message(field, rule, FormsFieldTypes.MSG_PATTERN_MISMATCH);
            }
            case FormsValidation.FILE -> {
                if (!mapping.is(FormsFieldTypes.INPUT_FILE)) {
                    return false;
                }
                acceptedFiles(field, rule);
                noMessage(field, rule);
            }
            case FormsValidation.FILE_NUMBER -> {
                if (!mapping.is(FormsFieldTypes.INPUT_FILE)) {
                    return false;
                }
                field.property(FormsFieldTypes.MULTIPLE, severalFiles(rule));
                noMessage(field, rule);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private static void bounds(ImportedField.Builder field, FormsValidation rule, FormsFieldTypes.Mapping mapping,
                               String minProperty, String minOption, String maxProperty, String maxOption) {
        String min = within(field, mapping, minProperty, plain(rule, minOption));
        String max = within(field, mapping, maxProperty, plain(rule, maxOption));
        field.property(minProperty, min);
        field.property(maxProperty, max == null || max.isBlank() ? aboveDefault(field, mapping, maxProperty, min) : max);
    }

    /**
     * The minimum, as the maximum of a field Forms gave none, when the default maximum of the type is below that
     * minimum, and reported: no value could fill the field otherwise. Null, so that the default applies, in any other case.
     */
    private static String aboveDefault(ImportedField.Builder field, FormsFieldTypes.Mapping mapping, String property, String min) {
        Long preset = FormsFieldTypes.defaultValue(mapping.nodeType(), property);
        if (preset == null || min == null || min.isBlank()) {
            return null;
        }
        long floor;
        try {
            floor = Long.parseLong(min.trim());
        } catch (NumberFormatException e) {
            return null;
        }
        if (floor <= preset) {
            return null;
        }
        field.report(ImportNote.action("field.defaultBoundRaised", SETTING, property, VALUE, String.valueOf(preset), KEPT, min.trim()));
        return min.trim();
    }

    /**
     * A bound brought to the nearest end of the range its type constrains it to, and reported: the writer cannot set
     * a value outside the range. A value that is no number is left to the writer, as on a type without a range.
     */
    private static String within(ImportedField.Builder field, FormsFieldTypes.Mapping mapping, String property, String value) {
        FormsFieldTypes.Range range = FormsFieldTypes.range(mapping.nodeType(), property);
        if (range == null || value == null || value.isBlank()) {
            return value;
        }
        long bound;
        try {
            bound = Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return value;
        }
        long kept = range.clamp(bound);
        if (kept != bound) {
            field.report(ImportNote.action("field.boundClamped", SETTING, property, VALUE, value.trim(), KEPT, String.valueOf(kept)));
        }
        return String.valueOf(kept);
    }

    /** The message of the rule, per language, into each slot the type has for it. */
    private static void message(ImportedField.Builder field, FormsValidation rule, String... slots) {
        Map<String, String> messages = rule.messages();
        if (messages.isEmpty()) {
            return;
        }
        for (String slot : slots) {
            field.i18nProperty(slot, messages);
        }
    }

    /** A rule whose settings carry but whose custom message has no slot on the type. */
    private static void noMessage(ImportedField.Builder field, FormsValidation rule) {
        if (!rule.messages().isEmpty()) {
            field.report(ImportNote.action("field.ruleMessage", RULE, rule.type()));
        }
    }

    private static String severalFiles(FormsValidation rule) {
        String number = plain(rule, FormsOptionNames.FILE_NUMBER);
        return number != null && !"1".equals(number.trim()) ? "true" : null;
    }

    /**
     * The {@code accept} of the file field from the groups the Forms rule selected, a JSON list of
     * {@code {key, value, selected}} where the value is a MIME regular expression ({@code fileValidation.wzd}):
     * the groups {@code accept} can say are written, {@code all} restricts nothing, and the others, such as
     * {@code doc}, a regular expression over the office types, are reported.
     */
    private static void acceptedFiles(ImportedField.Builder field, FormsValidation rule) {
        String json = plain(rule, FormsOptionNames.FILE_TYPE);
        if (json == null || json.isBlank()) {
            return;
        }
        List<String> accept = new ArrayList<>();
        List<String> unmapped = new ArrayList<>();
        try {
            JSONArray groups = new JSONArray(json);
            for (int i = 0; i < groups.length(); i++) {
                JSONObject group = groups.optJSONObject(i);
                if (group == null || !group.optBoolean("selected")) {
                    continue;
                }
                String key = group.optString("key");
                if (ALL_FILE_TYPES.equals(key)) {
                    return;
                }
                String mapped = FILE_TYPES.get(key);
                if (mapped != null) {
                    accept.add(mapped);
                } else {
                    unmapped.add(key + " (" + group.optString("value") + ")");
                }
            }
        } catch (JSONException e) {
            field.report(ImportNote.action("field.fileTypes", "types", json));
            return;
        }
        if (!accept.isEmpty()) {
            field.property(FormsFieldTypes.ACCEPT, String.join(",", accept));
        }
        if (!unmapped.isEmpty()) {
            field.report(ImportNote.action("field.fileTypes", "types", String.join(", ", unmapped)));
        }
    }

    private void fillByKind(ImportedField.Builder field, FormsField definition, FormsLabel label,
                            Map<String, String> titles, String buildingLang, FormsFieldTypes.Mapping mapping) {
        String kind = definition.kind();
        if (FormsFieldTypes.isMultipleChoice(kind) && mapping.is(FormsFieldTypes.SELECT)) {
            field.property(FormsFieldTypes.MULTIPLE, "true");
        }
        if (mapping.is(FormsFieldTypes.SELECT) || mapping.is(FormsFieldTypes.RADIO) || mapping.is(FormsFieldTypes.CHECKBOX)) {
            fillOptions(field, definition, label, kind, titles, buildingLang);
        }
        switch (kind) {
            case FormsFieldTypes.KIND_TEXT_AREA -> field.property(FormsFieldTypes.ROWS, plain(definition, FormsOptionNames.ROWS));
            case FormsFieldTypes.KIND_HIDDEN -> field.property(FormsFieldTypes.VALUE, plain(definition, FormsOptionNames.VALUE));
            case FormsFieldTypes.KIND_SWITCH -> {
                if (mapping.is(FormsFieldTypes.SWITCH)) {
                    field.i18nProperty(FormsFieldTypes.ON_LABEL, valuesOf(definition.option(FormsOptionNames.TEXT_ON)));
                    field.i18nProperty(FormsFieldTypes.OFF_LABEL, valuesOf(definition.option(FormsOptionNames.TEXT_OFF)));
                } else {
                    field.options(trueFalseOptions(definition, titles.keySet()));
                }
            }
            case "rating" -> field.property(FormsFieldTypes.MAX_VALUE, plain(definition, FormsOptionNames.MAX));
            case FormsFieldTypes.KIND_PASSWORD -> {
                // no imported action receives a sensitive value: the author adds the one that consumes it
                field.report(ImportNote.action("field.passwordRecreated"));
                String show = plain(definition, FormsOptionNames.SHOW_PASSWORD);
                if (show != null && SHOW.equals(show.trim())) {
                    field.report(ImportNote.info("field.showPasswordToggle"));
                }
            }
            case ACCEPT_TERMS_KIND -> {
                if (mapping.is(FormsFieldTypes.CONSENT)) {
                    field.i18nProperty(FormsFieldTypes.STATEMENT, statementOf(field, definition, titles));
                }
            }
            default -> {
                // nothing more for the other kinds
            }
        }
    }

    private void fillOptions(ImportedField.Builder field, FormsField definition, FormsLabel label, String kind,
                             Map<String, String> titles, String buildingLang) {
        if ("countryList".equals(kind) && declaredOptionsSources.test(COUNTRY_SOURCE)) {
            field.optionsSourceKey(COUNTRY_SOURCE);
            return;
        }
        Map<String, List<String>> options = optionsOf(definition, label);
        if (!options.isEmpty()) {
            field.options(options);
        } else if (ACCEPT_TERMS_KIND.equals(kind)) {
            // no choices to take the stored value from: the one option is the accepted value, and the
            // answers are rewritten to it as for a consent (FormsSubmissionConverter)
            String language = titles.containsKey(buildingLang) || titles.isEmpty() ? buildingLang : titles.keySet().iterator().next();
            field.options(Map.of(language, List.of(FormsChoices.option(ACCEPTED, titles.getOrDefault(language, ACCEPTED)))));
        } else {
            field.report(ImportNote.action("countryList".equals(kind) ? "field.noCountries" : "field.noChoices"));
        }
    }

    /** The choices of the definition, per language, else those of the label node. */
    private static Map<String, List<String>> optionsOf(FormsField definition, FormsLabel label) {
        for (FormsOption choices : definition.choiceOptions()) {
            Map<String, List<String>> options = FormsChoices.options(choices.values().isEmpty() && choices.value() != null
                    ? Map.of(PLAIN_LANGUAGE, choices.value()) : choices.values());
            if (!options.isEmpty()) {
                return options;
            }
        }
        return label == null ? Map.of() : FormsChoices.options(label.choices());
    }

    /**
     * The statement of a consent, a rich text: the terms label of the box, as its visitors read it, in a
     * paragraph. The braces of the label mark the text the box rendered as a link to the terms file
     * ({@code firstPart <a>hrefLabel</a> lastPart} in the accept-terms directive): the text stays, the braces
     * go, and the file is reported for the author to link it in the statement. The title of the field when
     * the box has no terms label, or a label with no text once its braces go, else a title of another language.
     */
    private static Map<String, String> statementOf(ImportedField.Builder field, FormsField definition, Map<String, String> titles) {
        Map<String, String> terms = valuesOf(definition.option(FormsOptionNames.TERMS_LABEL));
        Map<String, String> statement = new LinkedHashMap<>();
        if (terms.isEmpty()) {
            titles.forEach((language, title) -> statement.put(language, paragraph(title)));
            return statement;
        }
        String anyTitle = titles.values().stream().findFirst().orElse("");
        terms.forEach((language, text) -> {
            String label = LINK_TEXT.matcher(text).replaceAll("$1").trim();
            statement.put(language, paragraph(label.isBlank() ? titles.getOrDefault(language, anyTitle) : label));
        });
        String link = plain(definition, FormsOptionNames.LINK);
        if (link != null && !link.isBlank()) {
            field.report(ImportNote.action("field.termsLink", "link", link.trim()));
        }
        return statement;
    }

    private static String paragraph(String text) {
        if (text.isBlank()) {
            return text;
        }
        return "<p>" + text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "</p>";
    }

    private static Map<String, List<String>> trueFalseOptions(FormsField definition, Iterable<String> languages) {
        Map<String, List<String>> options = new LinkedHashMap<>();
        for (String language : languages) {
            String on = definition.option(FormsOptionNames.TEXT_ON) == null ? null : definition.option(FormsOptionNames.TEXT_ON).in(language);
            String off = definition.option(FormsOptionNames.TEXT_OFF) == null ? null : definition.option(FormsOptionNames.TEXT_OFF).in(language);
            options.put(language, List.of(
                    FormsChoices.option("true", on == null || on.isBlank() ? "true" : on),
                    FormsChoices.option("false", off == null || off.isBlank() ? "false" : off)));
        }
        return options;
    }

    private static List<ImportedAction> actionsOf(FormsForm form, List<ImportNote> report) {
        List<ImportedAction> actions = new ArrayList<>();
        boolean saved = false;
        for (FormsAction action : form.actions()) {
            if (action.is(FormsAction.SAVE_TO_JCR)) {
                actions.add(new ImportedAction(SAVE_ACTION_NAME, FmdbNodeType.SAVE_TO_JCR_ACTION, Map.of(), Map.of()));
                saved = true;
            } else if (action.is(FormsAction.SEND_EMAIL)) {
                actions.add(emailNotification(action, report));
            } else if (action.is(FormsAction.SEND_EMAIL_TO_SUBMITTER)) {
                actions.add(new ImportedAction(EMAIL_ACTION_NAME + "-submitter", FmdbNodeType.EMAIL_NOTIFICATION_ACTION,
                        Map.of(), nonBlankI18n(Map.of("subject", valuesOf(action.option(FormsOptionNames.SUBJECT))))));
                report.add(ImportNote.action("form.submitterMail"));
            } else if (!action.is(FormsAction.REDIRECT_TO_PAGE) && !action.is(FormsAction.REDIRECT_TO_URL)) {
                // a redirect is not one of these: the one Forms followed is added last (FormsRedirects)
                report.add(ImportNote.action("form.action", ACTION, action.type()));
            }
        }
        if (!saved) {
            report.add(ImportNote.action("form.notSaved"));
        }
        return actions;
    }

    /**
     * The notification keeps the {@code to} recipients alone: Formidable sends one message to one list,
     * so an address Forms kept in CC or BCC would be shown to every other recipient.
     */
    private static ImportedAction emailNotification(FormsAction action, List<ImportNote> report) {
        Map<String, String> properties = new LinkedHashMap<>();
        putPlain(properties, "to", emails(plain(action, FormsOptionNames.TO)));
        putPlain(properties, "from", emails(plain(action, FormsOptionNames.FROM)));
        String copies = copies(action);
        if (copies != null) {
            report.add(ImportNote.action("form.mailCopies", "copies", copies));
        }
        report.add(ImportNote.action("form.mailBody"));
        return new ImportedAction(EMAIL_ACTION_NAME, FmdbNodeType.EMAIL_NOTIFICATION_ACTION, properties,
                nonBlankI18n(Map.of("subject", valuesOf(action.option(FormsOptionNames.SUBJECT)))));
    }

    private static String copies(FormsAction action) {
        List<String> all = new ArrayList<>();
        for (String option : List.of(FormsOptionNames.CC, FormsOptionNames.BCC)) {
            String value = emails(plain(action, option));
            if (value != null) {
                all.add(value);
            }
        }
        return all.isEmpty() ? null : String.join(", ", all);
    }

    /**
     * The addresses of an e-mail option as Forms reads them ({@code SendEmailAction.getEmailsFromStringTable}):
     * the brackets and quotes of a value stored as a JSON list of strings are dropped, a plain value is kept.
     */
    static String emails(String stored) {
        if (stored == null) {
            return null;
        }
        String addresses = stored.replace("[", "").replace("]", "").replace("\"", "").trim();
        return addresses.isEmpty() ? null : addresses;
    }

    private void reportFormSettings(FormsForm form, List<ImportNote> report) {
        FormsForm.Settings settings = form.settings();
        if (settings.savable()) {
            report.add(ImportNote.action("form.saveForLater"));
        }
        if (settings.constrained()) {
            report.add(ImportNote.action("form.constraints"));
        }
        if (settings.displaysCaptcha()) {
            report.add(captchaConfigured ? ImportNote.info("form.captchaOn") : ImportNote.action("form.captchaOff"));
        }
    }

    /** The title of a plain button fills the submit label; the triple button's labels wait for spike 4 of the spec. */
    private static Map<String, Map<String, String>> buttonLabels(FormsForm form) {
        Map<String, Map<String, String>> labels = new LinkedHashMap<>();
        for (FormsField definition : form.fields()) {
            if (FormsFieldTypes.isButton(definition.kind())) {
                Map<String, String> title = nonBlank(definition.titles());
                if (!title.isEmpty()) {
                    labels.putIfAbsent("submitBtnLabel", title);
                }
            }
        }
        return labels;
    }

    private static ImportNote notRecreated(FormsField definition) {
        return switch (definition.kind()) {
            case FormsFieldTypes.KIND_PASSWORD -> ImportNote.action("form.passwordDropped", FIELD, definition.name());
            case "contentDisplay" -> ImportNote.info("form.contentDisplayDropped", FIELD, definition.name());
            default -> ImportNote.action("form.fieldDropped", FIELD, definition.name(), "source", definition.type());
        };
    }

    private static FormsLabel labelOf(FormsResults results, FormsField definition) {
        if (results == null) {
            return null;
        }
        return results.labels().values().stream()
                .filter(l -> definition.uuid() != null && definition.uuid().equals(l.fieldId()))
                .findFirst()
                .orElse(results.label(definition.name()));
    }

    private static Map<String, String> titlesOf(FormsForm form, String buildingLang) {
        Map<String, String> titles = nonBlank(form.titles());
        return titles.isEmpty() ? Map.of(buildingLang, form.name()) : titles;
    }

    static String relativePath(String exportPath) {
        int slash = exportPath.indexOf('/');
        return slash < 0 ? exportPath : exportPath.substring(slash + 1);
    }

    private static String plain(FormsField definition, String option) {
        FormsOption found = definition.option(option);
        return found == null ? null : found.in(PLAIN_LANGUAGE);
    }

    private static String plain(FormsValidation rule, String option) {
        FormsOption found = rule.option(option);
        return found == null ? null : found.in(PLAIN_LANGUAGE);
    }

    private static String plain(FormsAction action, String option) {
        FormsOption found = action.option(option);
        return found == null ? null : found.in(PLAIN_LANGUAGE);
    }

    private static Map<String, String> valuesOf(FormsOption option) {
        if (option == null) {
            return Map.of();
        }
        return option.values().isEmpty() && option.value() != null ? Map.of(PLAIN_LANGUAGE, option.value()) : nonBlank(option.values());
    }

    private static void putPlain(Map<String, String> properties, String key, String value) {
        if (value != null && !value.isBlank()) {
            properties.put(key, value);
        }
    }

    private static Map<String, String> nonBlank(Map<String, String> byLanguage) {
        Map<String, String> kept = new LinkedHashMap<>();
        byLanguage.forEach((language, value) -> {
            if (value != null && !value.isBlank()) {
                kept.put(language, value);
            }
        });
        return kept;
    }

    private static Map<String, Map<String, String>> nonBlankI18n(Map<String, Map<String, String>> properties) {
        Map<String, Map<String, String>> kept = new LinkedHashMap<>();
        properties.forEach((key, byLanguage) -> {
            if (!byLanguage.isEmpty()) {
                kept.put(key, byLanguage);
            }
        });
        return kept;
    }

    /** A fieldset being filled while its fields are read. */
    private static final class Fieldset {
        private final String name;
        private final Map<String, String> titles;
        private final List<ImportedElement> children = new ArrayList<>();
        /** The second half of a fieldset split around a matrix: its title is already written with the first. */
        private final boolean continued;

        Fieldset(String name, Map<String, String> titles) {
            this(name, titles, false);
        }

        Fieldset(String name, Map<String, String> titles, boolean continued) {
            this.name = name;
            this.titles = titles;
            this.continued = continued;
        }

        ImportedContainer toContainer() {
            return new ImportedContainer(name, ImportedContainer.FIELDSET, titles, children);
        }
    }
}
