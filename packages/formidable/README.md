# @jahia/formidable-library

The markup contract and the input-mask behaviour of [Formidable](https://github.com/Jahia/formidable)
forms, for Jahia JavaScript modules that render form fields of their own — a new field type, or a
view taking the place of a built-in one.

Formidable's client (inline validation, help texts, styling) recognises a field by its markup: the
`fmdb-*` class hooks, the help block the control references, the `data-fmdb-msg-*` attributes
carrying custom validation messages. This package is the code Formidable's own views are built on.
Import it rather than copying the markup: a change of contract then surfaces as a type error when
your module builds, not as a silent drift.

## Installation

```sh
yarn add @jahia/formidable-library
```

React 19 is a peer dependency, as in every Jahia JavaScript module, and so is
`@jahia/javascript-modules-library`, which the server entry point calls. Both are optional: the
`logic-sources` entry point needs neither. The package follows
Formidable's version numbers: take the version matching the Formidable release your module
targets.

## What it exports

### Help text

`HelpText` renders the help block — `div.fmdb-form-help` with the id `helpTextId(nodeId)`, that is
`help-<nodeId>` — and nothing without a text. The control references the block through
`aria-describedby`. The text is contributor-authored rich text, rendered as HTML. A rendering that
shows the help twice (above and below the field) renders the repeat with `decorative`: no id, hidden
from assistive technology, so a screen reader hears the help once.

```tsx
const helpId = helpText ? helpTextId(currentNode.getIdentifier()) : undefined;

<HelpText id={helpId} text={helpText} />
<input id={`input-${currentNode.getIdentifier()}`} aria-describedby={helpId} className="fmdb-form-control" />
<HelpText text={helpText} decorative />
```

### Validation messages

`validationDataAttributes(props)` turns the custom-message props of the validation mixins
(`fmdbmix:validationMessages`, `fmdbmix:textValidationMessages`,
`fmdbmix:rangeValidationMessages`) into the `data-fmdb-msg-*` attributes the validation client
reads. Type your props with `BaseValidationMessageProps`, `TextValidationMessageProps` or
`RangeValidationMessageProps`, and spread the result on the control:

```tsx
interface MyFieldProps extends TextValidationMessageProps {
  "jcr:title"?: string;
  // …
}

<input {...validationDataAttributes(validationMsgs)} />
```

### Input mask

A mask — `9` a digit, `A`/`a` a letter upper- or lower-cased, `X`/`x` an alphanumeric upper- or
lower-cased, anything else a fixed literal — stands for three things:

- `maskToPattern(mask)` — the HTML `pattern` the browser and the server validate against;
- `applyMask(value, mask)` — a value formatted by the mask, for a prefilled default;
- `useMask({mask})` — the formatting while typing, in a client island: the hook returns an
  `inputRef`, a `handleInput` handler (for the input's `onInput`) that formats the value and keeps
  the caret where the user is editing, and `formatValue`.

```tsx
// MyField.client.tsx
import { useMask } from "@jahia/formidable-library";

export default function MaskedInput({ mask, defaultValue, inputAttributes }) {
  const { inputRef, handleInput } = useMask({ mask });
  return <input {...inputAttributes} ref={inputRef} defaultValue={defaultValue} onInput={handleInput} />;
}
```

### Choice fields

A choice field stores its options in the `options` property of `fmdbmix:manualOptions`, one JSON
object per option, or reads them from a source: a declared choicelist, categories or contents.
Three exports render them the way Formidable's radio, checkbox and select do:

- `resolveFieldOptions(currentNode, options, renderContext)`, from the
  **`@jahia/formidable-library/server`** entry point, returns `{choices, sourceError}`, the options to
  render in every mode. Manual options come aligned on the site's default language, whose values the
  submission validation accepts. The function also declares the cache dependencies that keep a
  rendered field current. It calls the engine on the server, so it has an entry point of its own,
  which a client island never imports.
- `parseChoices(options)` reads the stored JSON into `{value, label, selected}` entries.
- `OptionsSourceError` is what the field renders when `sourceError` is true: the
  `data-fmdb-source-error` block that keeps the form of a required field from being submitted. The
  `message` is yours to translate.

```tsx
import { OptionsSourceError } from "@jahia/formidable-library";
import { resolveFieldOptions } from "@jahia/formidable-library/server";

const { choices, sourceError } = resolveFieldOptions(currentNode, options, renderContext);
if (sourceError) {
  return <OptionsSourceError label={label} required={required} message={t("optionsUnavailable")} />;
}
```

The server entry point needs `@jahia/javascript-modules-library`, a peer dependency every Jahia
JavaScript module already has. `resolveFieldOptions` types the node by the members it reads
(`ChoiceFieldNode`), which a `JCRNodeWrapper` satisfies.

### Conditional-logic sources

`@jahia/formidable-library/logic-sources` is the contract of a source of conditional logic that
your module adds: a rule then shows or hides a field on a state your module reads, such as a
property of the visitor's profile. It holds types and constants only, no React, so a jContent
bundle and a plain page script both use it. A source has two halves with the same id
(`<module>:<name>`) and the same config key:

- the editor half, an `EditorLogicSource` your jContent bundle registers:
  `registry.add(LOGIC_SOURCE_REGISTRY_TYPE, "acme:segment", source)`;
- the page half, a `PageLogicSource` your page script pushes:
  `(window.formidableLogicSources ??= []).push(source)`, before or after Formidable's script runs.

A rule on a source that no module registered fails closed: the rule is false on the page and on the
server, so its field stays hidden unless another rule matches under "at least one rule matches". [Conditional logic field resolution](https://github.com/Jahia/formidable/blob/main/docs/architecture/conditional-logic-field-resolution.md)
describes the registration and the evaluation.

These, with the help text, validation, mask and logic-source exports above, are the whole public
API: the mask tokens and the caret arithmetic the hook is built on stay inside the package.

## Documentation

- [How to extend views and elements from a third-party module](https://github.com/Jahia/formidable/blob/main/docs/extension/how-to-extend-views-and-elements-from-third-party-module.md) — the rendering contracts, the HTML conventions of a custom field
- [Custom validation](https://github.com/Jahia/formidable/blob/main/docs/architecture/custom-validation.md) — the `data-fmdb-msg-*` attributes and how the client uses them
- [Styling a form](https://github.com/Jahia/formidable/blob/main/docs/styling/README.md) — the class hooks and CSS variables
- [The samples module](https://github.com/Jahia/formidable/tree/main/jahia-test-module/formidable-test-module-samples-tsx) — a module of this kind, built on the package

## Inside this repository

`packages/formidable` is a workspace of the monorepo. `formidable-elements`,
`formidable-extended-inputs` and the samples module depend on it as
`"@jahia/formidable-library": "workspace:*"`: Yarn links the sources (`exports` → `src/index.ts`), every
module builds against the current code, and a change of contract is fixed in the same pull request
as the views it affects. The tarball on npm is the same code, packed from `dist/` by the release
workflow (`yarn pack` applies `publishConfig.exports`).

Do not write a version range in one of these modules to "test the published package": a range that
matches the workspace version resolves to the workspace, not to npm (Yarn's
`enableTransparentWorkspaces`, on by default). From inside the monorepo only the `npm:` protocol
forces the registry — `"@jahia/formidable-library": "npm:^0.5.0"`. A module outside this repository has no
such workspace: `yarn add @jahia/formidable-library` simply goes to npm.

## Versioning

Every export is public API. The package is released with Formidable under the same version
number, from this repository, and a change of contract is called out in the release notes.
