# Class hooks

Stable class names, kept across releases. Most are rendered server-side; the multi-step navigation,
the submission messages, the selected-files list and the validation messages are drawn by the
client, under the same names. Where each one sits in the rendered tree is drawn in
[Styling a form](README.md#what-the-markup-looks-like); the values that size and colour them are in
[CSS variables](css-variables.md).

## The form and its fields

| Class | Element |
|---|---|
| `fmdb-form` | The `<form>`; carries `data-fmdb-edit-mode="true"` in the Page Builder. In jContent's inspection previews it is a `div` carrying `data-fmdb-cm-view="true"` (see below) — avoid qualifying rules with the tag (`form.fmdb-form`) |
| `fmdb-form-intro` | The introduction rich text |
| `fmdb-content`, `fmdb-content-text` | A rich-text content block placed among the fields |
| `fmdb-form-group` | The wrapper of one field (label + control + help); `fmdb-radio-group`, `fmdb-checkbox-group`, `fmdb-captcha` refine it |
| `fmdb-form-element` | The wrapper of each element rendered inside a step or a fieldset (an element placed directly in the form has none) |
| `fmdb-form-label`, `fmdb-file-label`, `fmdb-radio-label`, `fmdb-checkbox-label` | Field labels. A file field carries `fmdb-form-label fmdb-file-label`, so a rule written for every label reaches it too; the radio and checkbox ones label an option, not the field, whose label is the group legend |
| `fmdb-group-legend` | Legend of a radio or checkbox group |
| `fmdb-group-items`, `fmdb-group-item` | Options of a radio or checkbox group |
| `fmdb-required-indicator` | The `*` of a required field |
| `fmdb-visually-hidden` | Text hidden on screen and read by screen readers: the translated "required" beside the `*` in the legend of a required checkbox group |
| `fmdb-form-control` | Inputs, selects and textareas |
| `fmdb-options-source-error`, `fmdb-field-error` | A choice field whose options source is unavailable: its group carries the first, with `data-fmdb-source-error="blocking"` or `"optional"`, and the message paragraph the second |
| `fmdb-fieldset`, `fmdb-fieldset-legend`, `fmdb-fieldset-elements` | A fieldset, its legend, and the wrapper of its fields |
| `fmdb-matrix`, `fmdb-matrix-header`, `fmdb-matrix-corner`, `fmdb-matrix-column` | A fieldset rendered with the **Matrix** view (see [Styling a form](README.md#the-matrix-view-of-a-fieldset)): the fieldset carries the first, with `--fmdb-matrix-columns` set inline to the number of options, and holds a heading row (`aria-hidden`) of one empty corner cell and one cell per option. Its radio and checkbox groups keep their usual hooks; only the stylesheet lays them out as rows |
| `fmdb-step`, `fmdb-step-title`, `fmdb-step-intro`, `fmdb-steps-nav`, `fmdb-step-indicator`, `fmdb-step-number`, `fmdb-step-label` | Multi-step structure and navigation; an indicator holds its number badge and its label |
| `data-fmdb-screen`, `data-fmdb-screen-active`, `data-fmdb-experience`, `data-fmdb-screens-ready` | One-at-a-time ([One-at-a-time](../architecture/one-at-a-time.md)): the screens of the current step, the one on display, `oneAtATime` on the form, and, on the form too, the sign that the island has marked the screens. The form moves between screens with `fmdb-prev-btn` and `fmdb-next-btn` |
| `fmdb-form-actions`, `fmdb-btn`, `fmdb-btn-primary`, `fmdb-btn-secondary`, `fmdb-btn-danger`, `fmdb-new-form-btn`, `fmdb-next-btn`, `fmdb-prev-btn` | Buttons, including the multi-step navigation pair; a Button field carries the variant the contributor chose (`primary`, `secondary`, `danger`). The modules style these hooks themselves (variables: `--fmdb-btn-*`). The message's button — new form, try again — is **outside** `<form>`, so a stylesheet scoping its buttons under `.fmdb-form` leaves that one raw |
| `fmdb-form-help` | Help text under a field (present on nearly every field), and under the legend of a fieldset that has one; the field's control, or the fieldset, points at it with `aria-describedby` |
| `fmdb-range`, `fmdb-range-row`, `fmdb-range-output`, `fmdb-range-end-label` | Range slider structure (variables: `--fmdb-range-gap`, `--fmdb-range-output-min-width`, `--fmdb-range-end-label-size`) |
| `fmdb-message`, `fmdb-message-content`, `fmdb-message-success`, `fmdb-message-error`, `fmdb-message-maintenance`, `fmdb-message-details`, `fmdb-message-error-details` | Submission feedback; the two `-details` classes sit on the `<small>` under an error, carrying the error code and the actions' progress |
| `fmdb-file-*` (`-input-container`, `-list`, `-item`, `-info`, `-name`, `-size`, `-remove`, `-selection-note`, `-selection-lead`, `-selection-problem`, `-selection-note-spoken`), `fmdb-selected-files`, `fmdb-selected-files-title` | File field and its selected files: `fmdb-selected-files` wraps the list under its heading, `fmdb-file-info` holds a file's name and size. `fmdb-file-selection-note` is the region of the files a selection left out, always in the page and empty when there is nothing to say: an `output` element with a lead line (`-selection-lead`) and one line per problem (`-selection-problem`). It carries `-selection-note-spoken` when no file is left: the field's error shows the message, and the region is only read aloud |
| `fmdb-validation-error`, `fmdb-invalid` | Inline validation (see [Custom validation](../architecture/custom-validation.md)); a field action's refusal lands in the same element |
| `fmdb-validation-warning` | The message of a field action set to warn only, under the field: the twin of `fmdb-validation-error` — same place, same `aria-describedby` — with no invalid state (see [Field actions](../architecture/field-actions.md)) |
| `fmdb-field-action-pending` | The wrapper of a field while a field action is asked about its value, with `aria-busy="true"`; the core fades the controls a little meanwhile |
| `fmdb-field-action-checking`, `fmdb-field-action-checking-glyph` | The line under a field while a field action is asked about its value — a turning glyph and "Checking…", `role="status"` — drawn where a message would be and gone with the answer; small and muted by default (variables in [CSS variables](css-variables.md#validation)) |
| `fmdb-logic-target` | Wrapper of an element driven by conditional logic (see below) |
| `fmdb-spinner` | The submission overlay |
| `fmdb-form-fields` | The field list — in edit mode only, where the authoring spacing below pads it |
| `fmdb-form-reference-empty` | A form reference with no form selected — in edit mode only |
| `fmdb-visual-edit` | The column around a form in the Page Builder frame of a form opened from its content folder (see [below](#the-page-builder-frame-of-a-standalone-form)); the form inside keeps its edit-mode hooks |

Every element wrapper also exposes `data-fmdb-node-name`, `data-fmdb-node-id` and
`data-fmdb-node-type`, for rules that target one field by name:
`.fmdb-form [data-fmdb-node-name="email"] { … }`.

A field a prefill filled (the jExperience integration, from the visitor profile) and the author made
read-only or hidden carries `data-fmdb-prefilled="readonly"` or `"hidden"` on that same wrapper: the
core tones the read-only one down and takes the pointer off its select, radio, checkbox and colour controls
(variables in [CSS variables](css-variables.md#prefilled-fields)), and hides the other inline, its value
still submitted.

Other `data-fmdb-*` attributes are functional markers the client reads, not styling hooks,
and they may change with the feature they serve: `data-fmdb-step` on each step wrapper (the
class `fmdb-step` is the hook), `data-fmdb-msg-*` on the controls (the contributor's validation
messages, see [Custom validation](../architecture/custom-validation.md)), `data-fmdb-logics` and
`data-fmdb-logic-value` (conditional logic, see
[How to extend views and elements](../extension/how-to-extend-views-and-elements-from-third-party-module.md)),
`data-fmdb-field-action` on the wrapper of a field with actions (`blur` or `submit`, when the
page asks the engine about the value — see [Field actions](../architecture/field-actions.md)),
`data-fmdb-sensitive="true"` on the wrapper of a field whose value is a secret, such as a password (the island
clears it and a form message never prints it, see
[Sensitive fields](../architecture/form-submission-flow.md#sensitive-fields)), and
`data-fmdb-content` on the wrapper of content such as rich text, which One-at-a-time shows with the
field after it ([One-at-a-time](../architecture/one-at-a-time.md)).

`data-fmdb-advance-on-change="true"` is a contract with the views of a field type, its own module's or
another module's: a view puts it on the element that holds the controls when one pick is the whole
answer (a radio group, a card, a rating, a scale). A One-at-a-time form moves to the next screen after
a pick there, unless the pick reveals content on the same screen, and the island adds the id of a hidden sentence saying so to the element's
`aria-describedby` ([How to extend views and elements](../extension/how-to-extend-views-and-elements-from-third-party-module.md#one-at-a-time)).

`data-fmdb-no-screen="true"` is a contract with the views of a field type in the same way: a view
puts it on one of its elements when the field shows nothing, and a One-at-a-time form gives the field
no screen.

## Surfaces: live, edit mode, inspection previews, standalone frame

The same hooks render on four surfaces. Three are told apart by an attribute on the `fmdb-form`
element: none in live, `data-fmdb-edit-mode="true"` in the Page Builder, `data-fmdb-cm-view="true"`
in jContent's inspection previews. The fourth is the Page Builder of a form with no page of its
own, told apart by the column around the form ([below](#the-page-builder-frame-of-a-standalone-form)).

jContent's scriptless preview surfaces (the preview drawer, the Content Editor preview)
render the `cm` view: an inspection of the form's content — every step stacked under its
title, logic-driven fields visible on their card, no buttons. There the `fmdb-form` hook is
a `div` (nothing submits), and it carries `data-fmdb-cm-view="true"` instead of the edit-mode
attribute: a stylesheet targets that surface with
`.fmdb-form[data-fmdb-cm-view="true"] { … }`. The form's own CSS and this module's
stylesheet apply; a template set's stylesheet only reaches previews opened from a page
(jContent injects the hosting page's CSS there).

In edit mode the form gets what authoring needs and live never sees: the field list is wrapped
in `fmdb-form-fields` (so it can be clicked around its steps), a form reference with no form
selected renders `fmdb-form-reference-empty`, and the form actions zone below is drawn after the
form. The spacing that comes with it is set by variables, in
[CSS variables](css-variables.md#authoring-spacing).

### The Page Builder frame of a standalone form

A form opened in the Page Builder from its content folder has no page of its own: jContent renders
it as the main resource of the content template of the `default` module, an otherwise empty page.
In that frame the form's `hidden.visualEdit` view wraps the form in `div.fmdb-visual-edit`, a
centred column, and includes the form's default view in it, so the form inside carries
`data-fmdb-edit-mode="true"` and every edit-mode hook above. jContent's header already names the
form, so the frame adds no title. The width and the spacing of the column are
[variables](css-variables.md#page-builder-frame-of-a-standalone-form).

The column needs three things:

- a jContent that opens a form from its content folder in the Page Builder: 3.9.1 or later
  ([Jahia/jcontent#2766](https://github.com/Jahia/jcontent/pull/2766));
- default 8.11.0 or later, which picks the `hidden.visualEdit` view in the edit frame
  ([Jahia/default#164](https://github.com/Jahia/default/pull/164)). With an older default the frame
  renders the form's default view, with no column;
- a template set that does not override the `content-template` of `default`. An override renders
  the form its own way, and may not pick this view.

The column never shows in preview or live, nor around a form placed in a page, through a form
reference or in an area. default picks `hidden.visualEdit` for the main resource of an edit-mode
render, whatever its template. So a template set that gives `fmdb:form` a template of its own shows
the column in that template too, in edit mode; there,
`--fmdb-visual-edit-max-width: none`, `--fmdb-visual-edit-margin: 0` and `--fmdb-visual-edit-padding: 0`
on `.fmdb-visual-edit` undo it.

## Conditional logic

Every element carrying at least one visibility rule is wrapped in `.fmdb-logic-target`
(server-rendered, so present in live, preview and edit mode; the current state stays in
`data-fmdb-logic-hidden`). Nothing is drawn in live. In edit mode
(`form[data-fmdb-edit-mode="true"]`) and in jContent's inspection previews
(`[data-fmdb-cm-view="true"]`, the other surface that shows logic-hidden fields) the core
lifts the element's form group on a light grey card with a soft shadow, shrunk to its
content, so contributors spot conditional fields. The card is drawn by variables, and can be
turned off or replaced: see [CSS variables](css-variables.md#conditional-logic).

## Actions zones (edit mode)

Actions run after the submission and have no place in the visitor's form, so on a page they
were invisible while authoring. In edit mode the form renders its action list as a zone of its
own, under the buttons: a header, one compact card per action — its rank in the execution
order (the list is orderable: dragging a card in the Page Builder reorders the pipeline), the
type icon, the contributor's title with the action's key parameter — the first small text or
choice property its type declares after the title (recipient, forward target), a choice shown
by its label —
and smaller, the type description its module declares for the Content Editor (the
`<type>.ui.tooltip` key of the module's resource bundle) — then the list's own **New Form
Action** button (the placeholder's accepted type is the `fmdbmix:formAction` mixin, so jContent
shows one button and then the type chooser). A form without any action gets a warning instead
of the cards: its submissions are neither stored nor sent.

Unlike the spacing above, the zone IS drawn (`aside.fmdb-authoring-actions`, light grey, dashed):
it is authoring chrome, not the visitor's form, and must read as such; a business stylesheet
does not style it. To order it after the buttons, the form is a flex column while authoring
(`form[data-fmdb-edit-mode="true"]`); its children were stacked blocks already. Nothing of the
zone exists in live, preview or the `cm` view.

Its structure, for the rare rule that must reach inside it — the
[variables](css-variables.md#form-actions-zone) are the intended surface:

| Class | Element |
|---|---|
| `fmdb-authoring-actions` | The zone, an `aside` |
| `fmdb-authoring-checks` | The zone of the **Quarantine checks** list of a form that holds its uploads in quarantine, next to `fmdb-authoring-actions` on the same `aside`; it sits between the actions zone and the **Actions after release** zone |
| `fmdb-authoring-deferred-actions` | The last zone of a form that holds its uploads in quarantine, the **Actions after release** list, next to `fmdb-authoring-actions` on the same `aside`; it sits under the checks zone |
| `fmdb-authoring-actions-header`, `fmdb-authoring-actions-title`, `fmdb-authoring-actions-hint` | The header row: the title (list icon and count) and the hint on the right |
| `fmdb-authoring-actions-glyph` | The list's type icon in the title, and the triangle of the warning |
| `fmdb-authoring-actions-empty` | The "no action" warning — and, with `fmdb-authoring-actions-unavailable`, the "no type" call-out of a field zone or of the checks zone |
| `fmdb-authoring-actions-list`, `fmdb-authoring-actions-item` | The ordered list of cards and each of its items |
| `fmdb-authoring-action` | One action card; carries `data-fmdb-action-type` with the action's node type |
| `fmdb-authoring-action-icon`, `fmdb-authoring-action-body` | The type icon and the text column beside it |
| `fmdb-authoring-action-line`, `fmdb-authoring-action-title`, `fmdb-authoring-action-detail` | The first line: the action's title (or its type label) and its key parameter |
| `fmdb-authoring-action-description` | The second line: the type's description |
| `fmdb-authoring-action-warning` | A warning inside a card, under its description: a redirect that an earlier redirect of the list comes before, or whose URL the redirect drops |

### The field actions zone

A field carrying actions gets the same zone one level down, under the field, in edit mode only: the
element wrapper renders the field's action list as `aside.fmdb-authoring-actions.fmdb-authoring-field-actions`
next to the field's own Page Builder module, attached to it as its child for jContent (so it moves with
the field and never counts among the fields), inset and tighter than the form's. Same header, cards, call-out (no field action yet: add one below) and create
button (the accepted type is `fmdbmix:fieldAction`), same cards — an action's settings are read in its
editor, for a field action as for a form action. On a site where no module enabled provides a field-action
type, the create button and the "add one below" call-out give way to one call-out in the colours of a fault
(no field-action type is enabled on this site: ask your administrator), drawn in the button's place. Nothing
of it exists in live, preview or the `cm` view. See [Field actions](../architecture/field-actions.md).

| Class | Element |
|---|---|
| `fmdb-authoring-field-actions` | The field's zone, next to `fmdb-authoring-actions` on the same `aside` — the hook that tells a field's zone apart from the zones of the form (the actions zone, and `fmdb-authoring-checks` and `fmdb-authoring-deferred-actions` on a form that holds its uploads) |
| `fmdb-authoring-actions-unavailable` | Added to the call-out (`fmdb-authoring-actions-empty`) drawn in the create button's place when no type of the list (a field-action type, or a check type) is enabled on the site, with `data-fmdb-authoring-state="no-type"`; coloured by `--fmdb-zone-actions-error-*` |

## Hidden field (edit mode)

A hidden input is never shown to the visitor, so its Page Builder box had no height and the field could
be reached only from the content tree. In edit mode it draws one line around the same hidden input: a
crossed-out eye, "Hidden field", the field's title (its name without one) and the value it sends, "No
value" when it sends nothing. The line is authoring chrome, drawn with the
[actions zones' variables](css-variables.md#form-actions-zone); nothing of it exists in live or preview.

| Class | Element |
|---|---|
| `fmdb-authoring-hidden-field` | The line, around the hidden `input` |
| `fmdb-authoring-hidden-field-glyph` | The crossed-out eye |
| `fmdb-authoring-hidden-field-label`, `fmdb-authoring-hidden-field-title`, `fmdb-authoring-hidden-field-value` | "Hidden field", the field's title, and its value |
| `fmdb-authoring-hidden-field-empty` | Next to `fmdb-authoring-hidden-field-value` when the field has no value |

## Captcha and sign-in (edit mode)

Two settings of a form show nothing of themselves while authoring, and each takes one line in edit mode,
drawn as the line of a hidden field. A form that displays a captcha leaves the widget out of the Page
Builder, and the provider script with it: no contributor solves a challenge there. Its line is a shield,
"Captcha enabled", and where the widget shows (preview and live). While the instance has no captcha set up,
the widget's keys or the verification's, the same line turns into the one loud line of the form, in fault
colours: a warning triangle, and the words that the form cannot be sent and that the administrator is the
one to tell — what to set is in the engine log and the administration guide, not in the Page Builder. A form
for signed-in visitors only gets a padlock, "Sign-in required", and the words that an anonymous visitor's
submission is refused. Nothing of these lines exists in live or preview.

| Class | Element |
|---|---|
| `fmdb-authoring-captcha` | The captcha line, next to `fmdb-authoring-hidden-field` on the same `div` — the hook that tells it from a hidden field; `data-fmdb-authoring="captcha"` |
| `fmdb-authoring-captcha-alert` | Added to the captcha line while the instance has no captcha set up, with `data-fmdb-authoring-state="unconfigured"`; coloured by `--fmdb-zone-actions-error-*` |
| `fmdb-authoring-sign-in` | The sign-in line, next to `fmdb-authoring-hidden-field` on the same `div`; `data-fmdb-authoring="sign-in"` |
| `fmdb-authoring-hidden-field-glyph`, `fmdb-authoring-hidden-field-label`, `fmdb-authoring-hidden-field-value` | The glyph (shield or padlock; the triangle is the actions zone's, `fmdb-authoring-actions-glyph`), the label, and the words |

## Extended inputs

The optional `formidable-extended-inputs` module adds seven fields — card, consent, password, phone, rating, scale
and switch — rendered server-side with no client island: every state is native HTML and CSS. Each keeps
the shared hooks of the form (`fmdb-form-group` on its wrapper, `fmdb-group-legend`, `fmdb-form-label`
on the phone's and the password's labels, `fmdb-required-indicator`, `fmdb-form-help`, `fmdb-form-control` on the
consent checkbox, the password input and the phone input) and adds
hooks of its own under the `fmdbext-` prefix. Its stylesheet hard-codes nothing without a
`--fmdbext-*` variable, set on `.fmdb-form` like the others
([CSS variables](css-variables.md#extended-inputs)).

| Class | Element |
|---|---|
| `fmdbext-card`, `fmdbext-card-items`, `fmdbext-card-item`, `fmdbext-card-input`, `fmdbext-card-label` | The card field: a `fieldset`, the grid of cards, and each card's radio input and label — the label is the card |
| `fmdbext-consent`, `fmdbext-consent-input`, `fmdbext-consent-label`, `fmdbext-consent-statement`, `fmdbext-consent-terms-link` | The consent field: its group, the checkbox, the label, the statement in it, and the link to the terms |
| `fmdbext-password`, `fmdbext-password-input` | The password field: its group, and the `type="password"` input, which keeps the look of a text input |
| `fmdbext-phone`, `fmdbext-phone-input` | The phone field: its group, and the `type="tel"` input, which keeps the look of a text input |
| `fmdbext-rating`, `fmdbext-rating-body`, `fmdbext-rating-items`, `fmdbext-rating-item`, `fmdbext-rating-input`, `fmdbext-rating-label` | The rating field: a `fieldset`, its body, the row of items (carries `data-fmdbext-icon`: `star`, `heart`, `thumb` or `number`), and each item's radio input and label |
| `fmdbext-scale`, `fmdbext-scale-body`, `fmdbext-scale-items`, `fmdbext-scale-item`, `fmdbext-scale-input`, `fmdbext-scale-label` | The scale field: a `fieldset`, its body, the row of chips, and each chip's radio input and label |
| `fmdbext-switch`, `fmdbext-switch-toggle-wrapper`, `fmdbext-switch-input`, `fmdbext-switch-toggle-label`, `fmdbext-switch-track`, `fmdbext-switch-text`, `fmdbext-switch-state`, `fmdbext-switch-state-on`, `fmdbext-switch-state-off` | The switch field in its `toggle` display mode: the group, the checkbox and its label, the track drawn beside the text, and the on/off state texts |
| `fmdbext-switch`, `fmdbext-switch-buttons`, `fmdbext-switch-button`, `fmdbext-switch-button-label` | The switch field in its `buttons` display mode: a `fieldset` holding two radio chips |
| `fmdbext-end-labels` | The minimum and maximum labels under a rating or a scale |
| `fmdbext-edit-warning` | A configuration warning shown to contributors in edit mode (a value clamped, a missing bound) |
