# Formidable Error Codes

When a form submission fails, the servlet returns a JSON body with an opaque error code:

```json
{ "success": false, "errorCode": "FMDB-006" }
```

When an action in the pipeline fails (`FMDB-008`), the response also includes action progress:

```json
{ "success": false, "errorCode": "FMDB-008", "actionsCompleted": 1, "actionsTotal": 3 }
```

- `actionsCompleted` — number of actions that finished successfully before the failure
- `actionsTotal` — total number of actions in the pipeline

When a field action refuses a value (`FMDB-015`), the response carries what the visitor is told, anchored on the field:

```json
{ "success": false, "errorCode": "FMDB-015",
  "messages": [ { "level": "error", "html": "We do not know this address", "field": "email" } ] }
```

- `level` — `error` for a refusal that blocks; the pre-check endpoint also answers `warning` for an action set to warn only
- `html` — the contributor's message, interpolated and escaped server-side, ready to render
- `field` — the node name of the refused field, what the page anchors the message on
- nothing else: the action node behind the message and its type stay in the server logs

The same array is the `messages` of the pre-check endpoint's answer, next to its `verdict` (`accept`, `advice`, `reject`).

An upload refusal carries an `upload` object with what the browser needs to explain the refusal. The codes of an
upload refusal are `FMDB-003`, `FMDB-019`, `FMDB-020`, `FMDB-021`, `FMDB-022`, and `FMDB-010` for a file type:

```json
{ "success": false, "errorCode": "FMDB-019",
  "upload": { "field": "document", "fileName": "report.pdf", "maxBytes": 10485760 } }
```

- `field`: the name of the field whose part is refused, a file field, or a text field for a text value over
  `uploadMaxFileSizeBytes`. The `field` key is absent for a refusal of the whole request (`FMDB-003`, `FMDB-021`, `FMDB-022`),
  and for a part of a field that the form does not declare.
- `fileName`: the name of the file as the visitor sent it, without a directory. The `fileName` key is present for a
  file refused with `FMDB-019` and for a file type refused with `FMDB-010`. It is absent for a text value, for a
  part of an undeclared field, and for a name that holds a character that a file name cannot hold, such as NUL. The
  browser must show the name as text, never as HTML.
- `maxBytes`: the size limit in bytes, for `FMDB-003` and `FMDB-019`. For a file of a file field (`FMDB-019`), it is
  the limit of the field, the lower of its own and the server's. For a file that the server reads, it is at most
  2,147,483,638 bytes, the size the server can hold in memory:
  [Upload limits of a file field](configuration.md#upload-limits-of-a-file-field).
- `maxFiles`: the file count limit, for `FMDB-020` (the limit of the field) and `FMDB-021` (the limit of the request).
- `maxParts`: the part count limit, for `FMDB-022`.

The object never holds a value of another field. A validation refusal of a text field (`FMDB-010`) has no `upload`
object.

Detailed reasons are written to server logs only and are never exposed to the caller.

## Glossary

| Code | HTTP status | Condition |
|---|---|---|
| `FMDB-001` | 415 | `Content-Type` is not `multipart/form-data` |
| `FMDB-002` | 400 | Required URL parameter `fid` is missing, blank, or not a valid UUID — or the `lang` parameter is not a valid language tag |
| `FMDB-003` | 413 | The request is larger than `uploadMaxRequestSizeBytes` from `org.jahia.modules.formidable.uploads.cfg`. The server refuses the request before it reads the body when the `Content-Length` header declares the size. For a chunked request, the server refuses it while it reads the body. The `upload` object gives `maxBytes`. On the field-action pre-check, the code also means that the body or the `value` exceeds `fieldActionMaxValueLength` |
| `FMDB-004` | 400 | Form node not found in the `live` workspace (invalid `fid`, form not published, or a form the caller cannot read). On the field-action pre-check (404): no such form for this visitor, or no field of that name carrying field actions |
| `FMDB-005` | 500 | CAPTCHA is required on the form but server-side verification is not fully configured (`captchaSiteKey` / `captchaSecretKey` / `captchaVerifyUrl` missing in `org.jahia.modules.formidable.captcha.cfg`) |
| `FMDB-006` | 400 | CAPTCHA token (`X-Formidable-Captcha-Token` header) is absent, expired, or rejected by the provider |
| `FMDB-007` | 400 | The multipart body is broken or cannot be read, for example a body cut before its closing boundary. A size or count limit has a code of its own (`FMDB-003`, `FMDB-019`, `FMDB-020`, `FMDB-021`, `FMDB-022`) |
| `FMDB-008` | the status the action chose (400/500 from the helpers, 403/502 from the forward action…), 422 when the failure carried none | An action in the pipeline failed (e.g. forward target returned non-2xx, email could not be sent) |
| `FMDB-009` | 401 | Authentication required — the form carries `fmdbmix:authenticatedOnlyForm` and the current user is Guest. The field-action pre-check answers it too, for the same forms |
| `FMDB-010` | 400 | Submitted data failed validation — possible causes: choice value not in the allowed set, invalid text format (email, date, datetime-local, color), field constraint violation, or an uploaded file that the field does not accept (its Accept setting within `uploadAllowedTypes`, or the whole list; none when the list is empty). A file passes only when its content, detected without its name, and its last extension both match the field's types: [Allowed file types](configuration.md#allowed-file-types). For a file, the `upload` object gives `field` and `fileName` |
| `FMDB-011` | 403 | Submission denied by the Jahia Security Filter check (for example, cross-origin request with no matching hosted `Origin` / `Referer`) |
| `FMDB-012` | 500 | Action list resolution failed — the pipeline could not read the `actions` list of the form from the repository. On a form that holds its uploads in quarantine, the code also covers the `deferredActions` list: the pipeline could not read it, or it holds an action whose type does not declare `fmdbmix:deferrableAction`. A release of a held submission gets the same code in its log when the form has no `deferredActions` list any more, or when the release resumes at an index below 0 or above the size of the list (the size itself runs no action) |
| `FMDB-013` | 400 | Conditional-logic coherence violation — the submission carries a value for a field the server can prove was hidden (from submitted values, or from the provider state the browser itself declared in the `X-Formidable-Logic-State` header). An honest browser never produces this: a hidden field's controls are disabled and not submitted |
| `FMDB-015` | 422 | A field action refused a value — the check of one field run server-side at submission (pipeline step 11b). The body carries a `messages` array naming the field (see below), which the form island anchors under that field, focused, with no global error message — the refusal reads as a validation failure |
| `FMDB-016` | 429 | The field-action pre-check endpoint (`/modules/formidable-engine/field-action`) refused the call: this client address exceeded `fieldActionRateLimitPerMinute` |
| `FMDB-017` | 422 | One field carrying blocking field actions holds more answers to judge than `fieldActionMaxValuesPerField` — repeats of one answer count once. Each answer may cost a provider call, so the submission is refused before any action runs. The body carries a `messages` array naming the field, as `FMDB-015` does; the form island anchors it under the field and keeps the form's global error message with the code |
| `FMDB-018` | 503 | The form holds its uploads in quarantine, the submission carries a file, and the platform cannot hold it. In two cases, no action ran, so nothing was stored and nothing was sent: no module that holds the uploads is installed; or the module `formidable-quarantine` is installed, the site of the form does not have it, and no other hold ranks below it (enable the module on the site). In the third case, that module failed to store the submission, and the actions on submission ran: the results of the form may hold the values of the submission, and its e-mails were sent. Check the results before you ask the visitor to submit again. The server log names the case. The client shows the error message of the form |
| `FMDB-019` | 413 | One part of the request, usually a file, is larger than its limit: the maximum file size of its file field when the field has a lower one, else `uploadMaxFileSizeBytes`. The server stops reading it at the limit. The `upload` object gives `maxBytes`, the limit that applied (at most 2,147,483,638 bytes for a file that the server reads), and `field` and `fileName` when they apply (see above): [Upload limits of a file field](configuration.md#upload-limits-of-a-file-field) |
| `FMDB-020` | 400 | One file field carries more files than its own limit: its maximum number of files when it is lower than `uploadMaxFileCount`, or one file for a field whose **Multiple files** is off. The server refuses the file after the limit before it reads its content. The `upload` object gives `field` and `maxFiles`: [Upload limits of a file field](configuration.md#upload-limits-of-a-file-field) |
| `FMDB-021` | 400 | The request carries more files than `uploadMaxFileCount`, all file fields together, counted as [Upload limits](configuration.md#upload-limits) states. The `upload` object gives `maxFiles` |
| `FMDB-022` | 413 | The request carries more parts than `uploadMaxPartCount`: one part per value of a field, one per file, declared or not. The server refuses the part after the limit at its header, before it reads it. The `upload` object gives `maxParts` |
| `FMDB-014` | 503 | Platform is in read-only maintenance mode and the form is presumed to write to the repository: it holds its uploads in quarantine (`fmdbmix:quarantine`), whatever its actions, or it has at least one action whose node type does not carry `fmdbmix:readOnlyCompatibleAction`. Also returned when an action execution hits the repository's own read-only rejection. The client shows a maintenance message instead of a technical error |
| `FMDB-500` | 500 | Unexpected internal, configuration, or provider/infrastructure verification error — check server logs (for example, invalid server-side validation metadata such as a malformed regex constraint, or a technical CAPTCHA verification failure) |

## The codes of the quarantine module

The module `formidable-quarantine` has its own codes, outside the submission servlet:

- The GraphQL API of the quarantine answers `CONFLICT`, `NOT_FOUND` or `FORBIDDEN` in `extensions.code` of an
  error.
- The download of a held file answers an HTTP status with a code, such as 409 `NOT_IN_REVIEW`.

[The error codes of the GraphQL API](quarantine.md#the-error-codes-of-the-graphql-api) and
[The answers of the download](quarantine.md#the-answers-of-the-download) give each code and its cause.

## Source

Error codes are defined in `formidable-engine/.../servlet/ErrorCode.java`.
