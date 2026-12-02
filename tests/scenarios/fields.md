# Fields E2E Coverage

The `fields` test suite verifies the form elements themselves: what each field
renders in live mode, how users interact with it, and whether the form can be
submitted with realistic field combinations.

This area is about field behavior and field integration in the rendered form:
input widgets, grouping, file selection, rich text rendering, and successful
submission flows involving the supported field types.

## Covered areas

- `20-all-field-types.cy.ts` - end-to-end submission of a live form using the
  supported field set, in single-step and multi-step variants, plus the
  multilingual form intro with resolved internal link and image (Jahia URL
  placeholders through the Form island props).
- `21-file-multiple-restrictions.cy.ts` - multiple file selection, client-side
  filtering of invalid files, and merge behavior across selections.
- `22-checkbox.cy.ts` - standalone checkbox and checkbox-group rendering and
  interaction.
- `23-radio.cy.ts` - standalone radio and radio-group rendering and selection.
- `24-select-options.cy.ts` - visible options, single-select, multi-select, and
  disabled-state rendering.
- `25-richtext.cy.ts` - rich-text rendering, including embedded links and
  images in live mode.
- `26-email-pattern-suggestions-length.cy.ts` - email-field constraints,
  browser validation stability, and successful submission after correction.
- `27-fieldset.cy.ts` - field grouping inside a fieldset in live mode.
- `28-file-save-all-fixtures.cy.ts` - upload persistence through the save-to-JCR
  action, including saved metadata for the fixture set.
- `29-file-fake-txt-rejected.cy.ts` - backend MIME detection rejects disguised
  uploads even when the browser-side accept filter allows them.
- `210-help-text.cy.ts` - contributor-authored help text (`helpText` rich text
  property on each field definition): HTML rendering below the label,
  `aria-describedby` wiring on controls and group fieldsets, multilingual
  resolution of internal page links and images (Jahia URL placeholders) on
  both the island-props path (checkbox group) and the server-rendered path
  (text input), and coexistence with inline validation errors.

- `230-file-upload-limits.cy.ts` - the upload limits of a file field (its
  maximum file size and number of files, set on the field node) and of the
  server:
  - at selection, one line per problem in the field's region: a type refused,
    a file too large with its name and the limit in the visitor's units, more
    files than the field takes, counting the files it already keeps;
  - the field kept no file: its error blocks the submission and takes the
    focus, and a right selection lifts it;
  - a field left with no file loses its error when the visitor dismisses the
    picker, and the field works again after a form reset;
  - a removal focuses the next remove button, else the previous one, else the
    input, and says what it removed;
  - a field without limits of its own is checked at selection against the
    server's limits;
  - the double extensions with real bytes: `test.pdf.exe` holding a PDF and
    `test.exe.pdf` holding bytes of no type;
  - French: units (`512 ko`), quotes and no-break spaces;
  - a direct request for each upload refusal, its status and its `upload`
    object: `FMDB-019`, `FMDB-020`, `FMDB-010`, `FMDB-021`, `FMDB-003`,
    `FMDB-022`;
  - what the visitor reads: `FMDB-019`, `FMDB-020` and `FMDB-010` under the
    field, the file name as text, for files put in the field without the
    browser's check; `FMDB-021` (in English and French), `FMDB-003` and
    `FMDB-022` above the form, each with its own sentence and its code;
  - a refusal under the field holds while the refused file stays selected,
    lifts when the files change without it, and the form then sends;
  - saving a field limit above the server's limit is refused with a message
    that names the server's limit, and a limit at the server's is saved;
  - after the server limit is lowered below a stored field limit, saving that
    same value again is refused, and so is a paste of the field, until the
    field's limit is lowered.

## Not covered here

- Inline validation behavior and validation flow are documented in
  [validation.md](./validation.md).
- Server-side fail-closed and submit-endpoint security behavior are outside the
  scope of this document.
