---
# Allowed version bumps: patch, minor, major
formidable: minor
---

The file upload field gets two validation messages that an editor can write: "File too large message" and "Too many files message". Each replaces the default message, in the browser and when the server refuses the upload (FMDB-019, FMDB-020). A message can name the file with `{{name}}`, the maximum size with `{{limit}}` and the maximum number of files with `{{count}}`. A size message without `{{name}}` gets the file name in front of it. A message left empty keeps the default one. `@jahia/formidable-library` exports `FileValidationMessageProps` for a view that renders a file field.
