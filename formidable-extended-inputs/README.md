# formidable-extended-inputs

Optional add-on field types for Formidable (see [issue #158](https://github.com/Jahia/formidable/issues/158)).

Keeps the core element set lean and HTML5-native while richer widgets live in this optional module.
It follows the third-party extension contract documented in
[`docs/extension/how-to-extend-views-and-elements-from-third-party-module.md`](../docs/extension/how-to-extend-views-and-elements-from-third-party-module.md)
and serves as a real-world validation of it.

## Field types

| Type                         | Description                                                                                              | Submitted value        |
| ---------------------------- | -------------------------------------------------------------------------------------------------------- | ---------------------- |
| `fmdbext:card`               | Single choice shown as a grid of clickable cards; options as on the radio (manual, source, categories, contents) | the picked option's value |
| `fmdbext:rating`             | Icon rating (stars / hearts / thumbs / number chips), configurable max (2–10), optional end labels       | number `1..max`        |
| `fmdbext:scale`              | Linear scale as number chips, configurable min/max/step, optional end labels                             | number                 |
| `fmdbext:scale` (view `nps`) | Standard Net Promoter Score presentation — forces 0–10, translated default end labels                    | number `0..10`         |
| `fmdbext:switch`             | Boolean yes/no; `toggle` or `buttons` display mode, presentation-only state labels                       | boolean `true`/`false` |
| `fmdbext:consent`            | Explicit terms/GDPR consent checkbox with rich-text statement and optional link to a terms page/document | `true`                 |
| `fmdbext:phone`              | Phone number as an `<input type="tel">`: the phone keypad on mobile, `tel` autofill, a default format pattern | the number in E.164 with the country selector, else as typed |
| `fmdbext:password`           | Password as an `<input type="password">`, a **sensitive field**: its value goes only to the actions that consume it (a sign-up or sign-in action of another module), never to Save to JCR, e-mail, forward or jExperience | none: kept from every action but the ones that consume it |

All types extend `fmdbmix:element` + `fmdbmix:validationMessages` (the phone and the password through `fmdbmix:textValidationMessages`), use the standard `fmdb-` markup
conventions (`name` = node name, `id` = `<type>-<uuid>`, `fmdb-form-group` wrapper), and render server-side.
One client island: the country selector of the phone. Everything else is native HTML + CSS.

## Design decisions (from issue #158)

- **Rating**: no half-steps (accessible radio-group model). Value stored as plain number; aggregation out of scope.
- **NPS**: implemented as a _view_ on the scale type, not a separate type.
- **Switch**: value is boolean; in `toggle` mode unchecked submits nothing (standard checkbox semantics) — use `buttons` mode when an explicit `false` answer is required.
- **Consent**: stored value is simply `true`; consent metadata (timestamp/version) is out of scope. The linked terms target **must be guest-readable**.

## Card field (issue [#421](https://github.com/Jahia/formidable/issues/421))

- **Same mixins as `fmdb:radio`**, `fmdbmix:choiceField` among them: the options editor and every options mode, the
  server-side check of the submitted value, conditional logic and the profile mapping work with no code of their own.
- **A card shows its option's label only.** An option holds a value, a label and a default selection; a description
  or an image would need a change to the options model and to its editor.
- **Native radios, the label drawn as the card**: the keyboard, the validation messages and the read-only
  lock of a prefill script (which takes the pointer off radios and labels) work as on the radio group.
- **The options come from `@jahia/formidable-library`**, as for the built-in choice fields: `resolveFieldOptions`
  from its `/server` entry point, `OptionsSourceError` with this module's message when a source cannot deliver.
- **`data-fmdb-advance-on-change`** on the group says one answer is enough: a One-at-a-time form
  ([One-at-a-time](../docs/architecture/one-at-a-time.md)) moves on once a card is picked. The Rating and Scale
  views carry it too.

## Phone field (issue [#459](https://github.com/Jahia/formidable/issues/459))

- **The mixins of a text field**: `fmdbmix:textField` and `fmdbmix:textValidationMessages`. Conditional logic
  (is filled, is empty, equals, contains), field actions and the profile mapping work with no code of their own,
  and the server checks the length bounds and the pattern.
- **Without the country selector, the format check is a pattern, not a phone library.** The `pattern` property is
  autocreated with a default that accepts an optional leading `+`, then digits, spaces, dots, hyphens and
  parentheses, with 6 to 15 digits (the E.164 maximum). The browser and the server check the same stored value. An author can replace it with a
  stricter pattern, or turn **Check the phone format** (`checkFormat`) off to accept any value.
- **The pattern is mandatory, and a switch turns the check off.** The Content Editor removes a property an author
  clears, and a copy of the node, such as a duplicated form, autocreates the default pattern again: a cleared
  pattern would come back on the copy. A `false` boolean survives the copy. The engine reads `checkFormat` on any
  field, so a field type with a default pattern reuses it.
- **The pattern is written for the `v` flag**, which the browser compiles a `pattern` attribute with: `(`, `)`
  and `-` are escaped in its character class, and Java reads the same expression with the same meaning. The CND
  writes each `\` as `\\`, because the CND lexer reads an escape in a quoted value.
- **`autocomplete` is autocreated as `tel`**, so the browser offers the visitor's full number. An author can set
  another token, such as `tel-national`, or `off`.
- **Without the country selector, the number is stored as the visitor typed it**: no normalisation, no mask. A
  fixed national format is already the mask of the text field.
- **The import of Jahia Forms still creates a text field** for a Forms phone field. Its mapping to `fmdbext:phone`
  when this module is deployed, as for the switch, the rating and the consent, is a follow-up.

### Country selector (issue [#159](https://github.com/Jahia/formidable/issues/159), phase 2)

- **The Content Editor proposes `countrySelector` as `true`**, so a new field shows it. The property is not
  autocreated: a field created before it has no value, which the view reads as off, and so has a copy or an import
  of such a field. An existing form keeps its plain input and its stored values.
- **The selector needs the format check.** With **Check the phone format** off, the field is the plain phone input,
  with no selector, and posts any value as typed, such as an extension.
- **[intl-tel-input](https://github.com/jackocnr/intl-tel-input) (MIT, no dependency) draws it in an island.** It
  shows the flag and the dial code beside the number, keeps digits only (a leading `+` for a paste or an autofill),
  formats the number with the spaces of its country, and switches the flag on a number pasted or autofilled with its
  dial code.
  The dial code shows beside the flag, so a trunk prefix the visitor types goes: `06 12 34 56 78` under +33 becomes
  `6 12 34 56 78`. A 0 goes as soon as the next digit is typed, since no number of a country whose prefix is 0
  starts with 0, and `00` stays. Another prefix (`1`, `8`, `06`) goes once libphonenumber drops it, when the number
  is long enough: a Russian 8 can also start a number (`8 800…`). Italy has no trunk prefix, so its 0 stays.
  The core (17 KB gzipped) and the number rules of libphonenumber (58 KB gzipped) load together once the island
  mounts, then the flag sprite. The stylesheet of intl-tel-input is a file of its own, which only a page with the
  selector loads. The texts of the selector come in `de`, `es`, `fr`, `it`, `nl` and `pt`, and English otherwise.
- **Once the selector has started, a hidden input named after the field carries the value**, as the range
  slider of formidable-elements does. The form posts it, the conditional logic reads it, and the jExperience
  prefill writes it and sends `formidable:prefill`, which the island turns into a formatted number. The island
  applies the `then` of the prefill itself, and hides no number it refuses. It checks again a number that the
  prefill wrote into the plain input before it started. Until it starts, without JavaScript, or when the library
  fails to load, the visible input keeps the name, the pattern and the length bounds: the field is the plain phone
  input, and the server checks the pattern on the number as typed. A failed load leaves a warning in the browser
  console.
- **The stored value is the number in E.164**, such as `+33612345678`, which the default pattern accepts. The
  island refuses a number whose length does not fit its country, which libphonenumber calls a possible number (any
  type: mobile, landline, toll-free), and asks for a country when none is selected. It checks the author's pattern
  and length bounds on the E.164 value, as the server does. The field has no setting for the stored format: with
  the selector it stores E.164, and without it the number as typed.
- **The suggested country** is the region of the first browser language that names an offered country, then the
  author's **Default country**, else none. It comes first in the list, then the **Top countries**. A letter typed in
  the open list moves to the first country whose name starts with it.
- **Allowed countries** narrow the list, and the island refuses a number of another dial code, a number of no country
  such as `+800` included. A Default country or a Top country outside them is ignored. A code that intl-tel-input
  does not list is ignored too, with a warning in the browser console. When it lists none of them, the field keeps
  the plain input. The server checks only the pattern: the
  engine has no phone library.

## Password field (issue [#447](https://github.com/Jahia/formidable/issues/447))

- **A sensitive field**: the type carries `fmdbmix:sensitiveField`. The submission pipeline sets its value apart
  from every other one and hands it only to a contextual action whose `sensitiveFieldsConsumed` opts in, and to the
  field actions whose Java type consumes sensitive values. Save to JCR, the e-mail actions, forward, the response
  (so jExperience) and the logs never see it. See "Sensitive fields" in
  [`form-submission-flow.md`](../docs/architecture/form-submission-flow.md#sensitive-fields).
- **Never `fmdbmix:profileMappableField`, a value kind nor `fmdbmix:fileField`**: no jCustomer mapping, no
  conditional-logic rule reads it, and no upload carries it. `scripts/check-field-markers.mjs` fails on a type of
  this repository that declares one of them with `fmdbmix:sensitiveField`.
- **No default value**: the markup of a password field holds no secret.
- **`autocompleteMode`** picks `new-password` (sign-up, password change) or `current-password` (sign-in) for the
  browser's password manager.
- **`maxLength` is autocreated as 128, and mandatory**: an author can change it, never clear it. The consuming action
  hashes the password, and an unbounded one is a cost for nothing. The view renders `maxlength="128"` for a
  node without the property. The rules of the password itself (letters, digits, symbols) belong to the action that receives it.
- **In the browser**: the wrapper carries `data-fmdb-sensitive="true"`, which the browser reads to recognise a secret.
  A form message never prints it through a `${...}` placeholder, and the island empties it after a refused
  submission and after a redirect fallback.

## Known limitations

- Content-type icons are placeholders (copies of the generic component icon).

(Two earlier limitations were lifted before release: the fields now carry the engine's
semantic mixins — `fmdbmix:numberField` / `fmdbmix:booleanField`, validated server-side
with their bounds — and they can be used as conditional-logic sources.)

## Build & deploy

Same workflow as `formidable-elements`:

```bash
yarn install          # from repo root
cd formidable-extended-inputs
yarn build            # tsc + vitest + vite build + yarn pack -> dist/package.tgz
yarn deploy           # jahia-deploy to the local Jahia
```

Requires `formidable-elements` and `formidable-engine` to be deployed first.
