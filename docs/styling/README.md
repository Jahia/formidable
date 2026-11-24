# Styling a form

How a template set — or, exceptionally, a form's own custom CSS — styles the forms rendered by
`formidable-elements` and by the optional `formidable-extended-inputs` module. Two pages carry the
contract; this one says how the pieces fit together:

- [Class hooks](class-hooks.md) — the stable class names the markup carries, the `data-` attributes
  that go with them, and the surfaces (live, edit mode, inspection previews, the Page Builder frame
  of a standalone form) where they appear.
- [CSS variables](css-variables.md) — every value the base stylesheets hard-code, exposed for a
  template set to set.

## Where styles belong

A form's look normally belongs to the **site template set**, like any other content: ship the
rules in its stylesheet, targeting the class hooks. The **Custom CSS** field of a form
(`Style` section in Content Editor) is for the exceptional case where the site stylesheet cannot
be changed. Its content is injected in a `<style>` element next to the form, in live, preview
and edit mode alike, and it is **not scoped to the form**: a broad rule affects the whole page.

The base stylesheet of `formidable-elements` (`dist/assets/style.css`) carries the functional
rules — validation messages, the multi-step navigation, the spinner, the edit-mode cues — and,
since 0.5.0, one piece of plain looks: the **buttons**, which came out as the browser draws them
and made a form look unfinished wherever a template set had not styled them one by one. Fields,
labels and layout are still the template set's business. Every value the stylesheet hard-codes is
exposed as a CSS variable, so a template set overrides values without fighting selectors, and the
button rules are written at the lowest specificity (`.fmdb-btn`, one class) so that a rule of
yours scoped under `.fmdb-form` wins over them. The extended inputs follow the same rule with
their own prefix.

## What the markup looks like

Every form renders the same structure, whatever the template set. Most of it is server-rendered;
the multi-step navigation, the submission messages, the selected-files list and the validation
messages are drawn by the client under the same names. Read each line as *class on element*,
indented by nesting; `[…]` are attributes; the note on the right says when the branch exists.

The Page Builder frame of a standalone form adds a column around this structure, and no other
surface has the column. The island of the form sits between the column and the tree below, so
`.fmdb-visual-edit > .fmdb-form` matches nothing. A rule that reaches the form from the column uses
the descendant combinator, as in `.fmdb-visual-edit .fmdb-form`. `jsm-island` is no class hook,
because the JavaScript modules library of Jahia names that element and can rename it. Under
read-only maintenance the form renders no island, so the message sits directly in the column.

```text
div.fmdb-visual-edit                                    the Page Builder frame of a standalone form only: the column
└─ jsm-island                                           the island of the form, which holds the tree below
```

```text
div.fmdb-spinner                                        while a submission is in flight
div.fmdb-message.fmdb-message-{success|error|maintenance}
│                                                       after a submission (client) or under read-only maintenance (server)
└─ div.fmdb-message-content
   ├─ small.fmdb-message-details.fmdb-message-error-details   error code and actions' progress, under an error
   └─ button.fmdb-btn.fmdb-btn-secondary.fmdb-new-form-btn
form.fmdb-form [data-fmdb-edit-mode="true"]             the form; a div [data-fmdb-cm-view="true"] in inspection previews;
│                                                       [data-fmdb-experience="oneAtATime"] [data-fmdb-screens-ready] in One-at-a-time
├─ header.fmdb-form-intro                               introduction rich text
├─ nav.fmdb-steps-nav                                   multi-step forms, drawn by the client
│  └─ span.fmdb-step-indicator [aria-current="step"]    one per visible step
│     ├─ span.fmdb-step-number
│     └─ span.fmdb-step-label
├─ div [data-fmdb-node-*] (.fmdb-form-fields in edit mode)   the field list
│  ├─ div.fmdb-step [data-fmdb-step]                    multi-step forms; a single-step form has none
│  │  ├─ h2.fmdb-step-title
│  │  ├─ div.fmdb-step-intro
│  │  └─ div.fmdb-form-element [data-fmdb-node-name] [data-fmdb-node-id] [data-fmdb-node-type]
│  │     │                                              one per element; .fmdb-logic-target when a rule drives it;
│  │     │                                              [data-fmdb-field-action] and .fmdb-field-action-pending while a check runs, for a field with actions;
│  │     │                                              [data-fmdb-content] around rich text; [data-fmdb-screen] [data-fmdb-screen-active] in One-at-a-time
│  │     ├─ div.fmdb-content.fmdb-content-text          a rich-text block among the fields
│  │     ├─ fieldset.fmdb-fieldset (.fmdb-matrix [style=--fmdb-matrix-columns] with the Matrix view) [aria-describedby → its help]
│  │     │  ├─ legend.fmdb-fieldset-legend
│  │     │  ├─ div.fmdb-form-help                       the fieldset's own help text, when it has one
│  │     │  ├─ div.fmdb-matrix-header [aria-hidden]     Matrix view only: the heading row
│  │     │  │  ├─ span.fmdb-matrix-corner
│  │     │  │  └─ span.fmdb-matrix-column               one per option
│  │     │  └─ div.fmdb-fieldset-elements
│  │     │     └─ div.fmdb-form-element […]             the fieldset's elements, same wrapper
│  │     ├─ button.fmdb-btn.fmdb-btn-{primary|secondary|danger}   a Button field
│  │     ├─ input[type=hidden]                          a hidden field; in edit mode only, inside div.fmdb-authoring-hidden-field (its visible line)
│  │     └─ div.fmdb-form-group                         a field; a fieldset with .fmdb-radio-group | .fmdb-checkbox-group for a group
│  │        ├─ label.fmdb-form-label                    legend.fmdb-group-legend for a group; + .fmdb-file-label for a file
│  │        │  ├─ span.fmdb-required-indicator
│  │        │  └─ span.fmdb-visually-hidden             a required checkbox group: "required", read by screen readers only
│  │        ├─ input|select|textarea.fmdb-form-control  .fmdb-invalid while the value is invalid;
│  │        │                                           [data-fmdb-advance-on-change] on the element holding the controls of a field one pick answers
│  │        │  ┆ div.fmdb-group-items › div.fmdb-group-item › input.fmdb-form-control + label.fmdb-radio-label|.fmdb-checkbox-label
│  │        │  ┆ div.fmdb-file-input-container › … › div.fmdb-selected-files › ul.fmdb-file-list › li.fmdb-file-item  (file)
│  │        │  ┆ div.fmdb-range-row › input.fmdb-form-control.fmdb-range + output.fmdb-range-output   (range)
│  │        │  ┆ the extended inputs: their own fmdbext-* structure inside the group
│  │        ├─ div.fmdb-form-help
│  │        ├─ div.fmdb-validation-error                injected by the client under an invalid control
│  │        └─ div.fmdb-validation-warning              injected by the client under a field a field action warns about
│  │     └─ aside.fmdb-authoring-actions.fmdb-authoring-field-actions   edit mode only: the field actions zone, inside the field's wrapper
│  └─ div [data-fmdb-node-*] …                          an element placed directly in the form: same wrapper, no fmdb-form-element
├─ div.fmdb-authoring-hidden-field.fmdb-authoring-sign-in   edit mode only: a form for signed-in visitors only
├─ div.fmdb-form-group.fmdb-captcha                     a protected form, on its last step; in edit mode, div.fmdb-authoring-hidden-field.fmdb-authoring-captcha in its place (.fmdb-authoring-captcha-alert while the instance has no captcha set up)
├─ span [hidden]                                        One-at-a-time: the sentence a field that moves on with a pick points at
└─ div.fmdb-form-actions
   └─ button.fmdb-btn.fmdb-btn-{primary|secondary}      submit, reset; .fmdb-prev-btn and .fmdb-next-btn on a multi-step or One-at-a-time form;
                                                        in One-at-a-time without steps, reset sits next to submit on the last screen
aside.fmdb-authoring-actions                            edit mode only: the form actions zone, after the form
aside.fmdb-authoring-actions.fmdb-authoring-checks      edit mode only, a form that holds its uploads: the Quarantine checks zone
aside.fmdb-authoring-actions.fmdb-authoring-deferred-actions   edit mode only, a form that holds its uploads: the Actions after release zone
```

`┆` marks alternatives for the control of a field. The full list of hooks, with what each one
is, is in [Class hooks](class-hooks.md); the variables that size and colour these pieces are in
[CSS variables](css-variables.md).

## The matrix view of a fieldset

A fieldset has a second view, **Matrix**, picked in Content Editor under **Layout → View** (or
in the Page Builder's view chooser). It is for a fieldset whose fields are radio or checkbox
groups that share the same options — "How satisfied are you with the price / the service / the
delivery: Poor, Fair, Good" — and lays them out as a grid: one row per group, its legend in the
first column, one column per option, a heading row with the option labels above. A Jahia Forms
matrix imported into Formidable lands in such a fieldset.

The markup stays the one of the default view, with three additions: the class `fmdb-matrix`
and `--fmdb-matrix-columns` on the fieldset, and the heading row `fmdb-matrix-header`, which
is `aria-hidden` and comes after the fieldset's own help text when it has one: every input keeps its own label, clipped out of sight (`visually-hidden.css`), and its group, so a screen reader meets the
question and the option as it does anywhere else, and the heading row is for the eye. Everything
else is the stylesheet (`matrix.css`): each group becomes a grid, its legend floated to leave the
role of rendered legend and take the first cell, the rows striped. Under 36rem of width the rows fall back to the stacked layout of a group, labels
beside the options. The values are in [CSS variables](css-variables.md#matrix-fieldset).

The view asks three things of the fieldset's elements, and renders as the default view does
when one is missing: every element is a radio or checkbox field, each has at least two options
(a single option renders without a group), and they all carry the same option labels in the
same order. A fieldset in the Page Builder keeps the heading row and the row layout; the
Page Builder's own wrappers stack around them.

## Conventions

- **Two prefixes.** `fmdb-` for the core (`formidable-elements`), `fmdbext-` for the extended
  inputs. Anything else beside them in a `class` attribute is a hashed CSS-module class of the
  implementation (`_form_x1y2z3`): private, different at every build, never a target.
- **Three kinds of things in the markup.** *Class hooks*: stable names, kept across releases,
  the contract. *CSS variables* (`--fmdb-*`, `--fmdbext-*`): every value the base stylesheets
  hard-code; set them on `.fmdb-form` (or `:root`) rather than restyling the selectors. One
  exception to `.fmdb-form`: the submission message and its button are rendered **beside** the
  form, not inside it, so the variables they read — `--fmdb-btn-*` — have to be set on `:root`
  (or on `.fmdb-form, .fmdb-message`) or that button keeps the defaults while every other one
  follows you.
  *Data attributes*: some are part of the contract (`data-fmdb-node-name` to target one field,
  `data-fmdb-edit-mode` and `data-fmdb-cm-view` to target a surface, `data-fmdb-source-error`,
  `data-fmdb-logic-hidden`, `data-fmdb-prefilled`, `data-fmdb-action-type`, `data-fmdbext-icon`, the One-at-a-time
  markers `data-fmdb-experience`, `data-fmdb-screen`, `data-fmdb-screen-active` and `data-fmdb-screens-ready`, and
  `data-fmdb-advance-on-change` and `data-fmdb-no-screen` for a field type), the others are
  functional markers the client reads and may change with their feature — both lists are in
  [Class hooks](class-hooks.md).
- **Edit mode adds, live does not.** The Page Builder gets wrappers, spacing and the actions zone;
  nothing of it exists in live, so a stylesheet written against the hooks keeps its look while
  authoring.
- **A third-party field follows the same conventions**: see the HTML conventions for custom
  fields in [How to extend views and elements](../extension/how-to-extend-views-and-elements-from-third-party-module.md).

## Keeping the contract complete

Measured against the sources at `806417c` (2026-09-18): every class name and every variable the
modules render is in these two pages. No check keeps it so yet
([#305](https://github.com/Jahia/formidable/issues/305)); until one does, a hook or a variable
renamed, added or removed in the sources comes with its edit here.
