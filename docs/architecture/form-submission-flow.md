# Form Submission Flow

## Overview

Form submission is handled by `FormSubmitServlet`, a dedicated OSGi servlet registered via
the **OSGi HTTP Whiteboard** (`service = { HttpServlet.class, Servlet.class }`, `alias=/formidable-engine/form-submit`).
It operates **outside the Jahia render chain**, ensuring it is always the first consumer of
the multipart request stream.

The pipeline is driven by the child nodes of the `actions` node (`fmdb:actionList`)
autocreated on every `fmdb:form`. Actions are executed in order, as configured by the
contributor.

> **Why a dedicated servlet?**  
> For Guest users, Jahia's FileUpload filter consumes the multipart stream before Jahia
> `Action` services run. The servlet bypasses this filter entirely.

---

## Pipeline

```
Browser
  └─ POST multipart/form-data → /modules/formidable-engine/form-submit?fid=UUID&lang=fr
       + header X-Formidable-Captcha-Token: TOKEN when CAPTCHA is enabled
       FormSubmitServlet → FormSubmissionPipeline (outside Jahia render chain):

         Gate 0   FormSubmitServlet       PermissionService.hasPermission on the auto-applied
                                          `formidable-submit` scope (same-origin via
                                          Origin/Referer) — before the pipeline starts
         Step 1   verifyMultipart         Content-Type must be multipart/form-data
         Step 2   readRoutingParams       fid (UUID-validated) + lang read from URL query params  — 0 byte read
         Step 3   guardContentLength      early reject if Content-Length > max                    — 0 byte read
         Step 4   resolveFormNode         JCR getNodeByIdentifier(fid) in "live"                 — 0 byte read
         Step 5   verifyPlatformWritable  if the platform is in read-only mode and the form has
                                          fmdbmix:quarantine, or an action lacks
                                          fmdbmix:readOnlyCompatibleAction → FMDB-014            — 0 byte read
         Step 6   verifyAuthentication    if fmdbmix:authenticatedOnlyForm → reject Guest
         Step 7   verifyCaptcha           if fmdbmix:captchaProtectedForm → verify CAPTCHA header — 0 byte read
         Step 8   collectFormFieldInfo    walk form node: build the field whitelist —
                                          per-field type, allowed options, accept types,
                                          constraints (required, min/maxLength, pattern,
                                          min/maxDate, min/maxNumber) — plus the logic
                                          rules and the container hierarchy               — 0 byte read
         Step 9   parseMultipart          FIRST AND ONLY read of the request stream
                   ├─ every part counted at its header                → FMDB-022 past uploadMaxPartCount
                   ├─ undeclared fields skipped inline (not read, not stored), unless
                   │   the part declares a size over uploadMaxFileSizeBytes → FMDB-019
                   ├─ text fields  → validated → Map<String, List<String>>
                   │    ├─ choice fields (select, radio, checkbox): value checked against
                   │    │   allowed options declared in JCR
                   │    ├─ typed fields (email, date, datetime-local, color): format validated
                   │    └─ field constraints applied (required, minLength, maxLength, pattern,
                   │        minDate, maxDate)
                   ├─ request size counted while read (chunked body)  → FMDB-003
                   └─ file parts   → List<FormFile>
                        ├─ file counted before its content is read,     → FMDB-021 past uploadMaxFileCount,
                        │   a part with no name at its first byte          then FMDB-020 past the field's count
                        ├─ part size while read                         → FMDB-019 past the field's size
                        │   (each field limit: the lower of the field's setting and the server's)
                        ├─ Tika detection from the content alone
                        └─ content and last extension both among the allowed types
                           (field accept within the cfg list, or the cfg list)  → FMDB-010
         Step 9a  separateSensitiveValues the values of the fields carrying fmdbmix:sensitiveField (a password)
                                          are set apart: every plain action, enricher, the logic step and log line
                                          read the public map; only a ContextualFormAction whose
                                          sensitiveFieldsConsumed opts in, and the field actions that opt in,
                                          receive the sensitive one; a sensitive field sent with more than one
                                          non-blank value → FMDB-010 (see "Sensitive fields" below)
         Step 10  validateLogicCoherence  reject values submitted for fields provably hidden
                                          by conditional logic (see
                                          conditional-logic-field-resolution.md)
         Step 11  validateRequired        post-parse: check required fields absent from the
                                          submitted body (e.g. unchecked checkbox/radio)
         Step 11b runFieldActions         the BLOCKING field actions of the answered, visible fields run
                                          again server-side, on every non-blank value, in list order, on
                                          the shared verdict cache;
                                          the first refusal → FMDB-015 with messages[] anchored on the
                                          field (see field-actions.md)
         Step 12  dispatchActions         decide once who receives the uploads (see "The hold of the
                                          uploads" below), then execute fmdb:actionList nodes in order
                   ├─ fmdb:save2jcrAction:
                   │    - stores the submission under the site's formidable-results
                   │      (system session — see save-to-jcr.md)
                   ├─ fmdb:emailNotificationAction:
                   │    - subject + to normalized with FieldEscaper.headerSafe()
                   │    - HTML body uses FieldEscaper.html() for interpolated values
                   ├─ fmdb:emailContentAction:
                   │    - emails the submitted values; optionally attaches the validated
                   │      uploads (in memory), within the action's and the global caps
                   └─ fmdb:forwardAction:
                        - reads targetId from JCR node
                        - resolves URI via configService.resolveForwardTarget(targetId)
                          (targets defined in org.jahia.modules.formidable.formActions.cfg only)
                        - reconstructs multipart/form-data body with pre-parsed files
                        - POSTs to resolved URI

       └─ { "success": true, ...entries of the response enrichers, "redirect", "userMessage" }
          or { "success": false, "errorCode": "FMDB-XXX" }
  └─ show success or error message
```

### Sensitive fields

A field type whose value is a secret by nature declares `fmdbmix:sensitiveField` as a supertype, the way it declares
a value kind: the password input of `formidable-extended-inputs` (`fmdbext:password`) is the first. The marker is
**type-level**: there is nothing for an author to tick (decision D1 below). The metadata collector reads it at step 8,
and step 9a splits the accepted values in two maps right after parsing, which has validated every one of them. The
required check (step 11) and the field actions (step 11b) still judge every value, a password included:

```
parsed.parameters() ──► public map      every plain FormAction, the response enrichers (AcceptedSubmission),
                    │                   the field actions of the fields that are not sensitive, the log lines
                    └─► sensitive map   the fields carrying fmdbmix:sensitiveField: handed only to a
                                        ContextualFormAction whose sensitiveFieldsConsumed(actionNode) returns
                                        SensitiveFields.all(), and judged only by the field actions that opt in
```

Code that does not opt in is not filtered after the fact: the sensitive map is never handed to it, so a new action,
enricher or log line is safe without doing anything. The opt-in is a Java method of the handler, never a mixin
(decision D2): `ContextualFormAction#sensitiveFieldsConsumed(actionNode)` returns a `SensitiveFields`, a closed type
of the engine's `api` package. `SensitiveFields.none()` is the default and selects nothing. `SensitiveFields.all()`
selects every sensitive value of the form. A module reads a selection with `selectsAll()` and cannot build one of its
own: the class is final, and its constructor is private. A plain `FormAction` cannot opt in. A field action opts in with `FieldAction#consumesSensitiveValues()`, a boolean, since it
only ever sees its own field ([Field actions](field-actions.md#on-a-sensitive-field)).

What the pipeline guarantees, whatever the actions do:

| Surface | What happens to a sensitive value |
|---|---|
| Parsing and validation (steps 8-11) | judged like any field: required, minimum and maximum length, pattern. A sensitive field sent with more than one non-blank value is refused (FMDB-010): a password control sends one, and a second value would reach a consumer unjudged. The sensitive map holds only non-blank values, and a field left blank is not in it |
| Conditional logic (step 10, and the editor) | never an operand: step 10 evaluates without the sensitive values, the logic editor offers a sensitive field as no source, and a rule sourced on one is a broken source, which hides its target (fail-safe). In the browser, `LogicAwareRender` binds no rule sourced on a sensitive field, and `conditionalLogic.ts` keeps its target hidden, as on the server. A type that declares `fmdbmix:textField` too has it ignored, with one warning per type and conflicting marker (`FormFieldMetadataCollector`) |
| Save to JCR, e-mail notification, e-mail content, forward | never received: they are handed the public map, the value is not in it |
| Response enrichers, hence the jExperience `jexperience` block | never received: `AcceptedSubmission.parameters()` is the public map. The type is not `fmdbmix:profileMappableField` either; on a type that declares both, the jExperience module offers no mapping, never prefills and never sends the field, with one warning per type (`FieldShapes`). The jExperience section of the editor still shows on such a type, with no property to offer: a CND cannot take it off a type that declares both markers |
| Field actions (step 11b and the pre-check endpoint) | never one whose registered Java type does not opt in (`FieldAction#consumesSensitiveValues()`), dropped by `FieldActionDispatcher.runnable` for both entry points; a type no deployed module registers is an unavailable check, which the contributor's outage rule decides; the actions of a sensitive field run unless the logic proves the field hidden, even when a rule could not be evaluated (fail-safe), so a forged logic state never skips a password policy; no verdict cache entry is keyed by the value, and no DEBUG line carries an action's detail ([Field actions](field-actions.md#on-a-sensitive-field)) |
| Logs, error body | never: the parser logs reasons without values, `FormActionContext.toString()` names the fields only, the body never echoes a field. An action that was handed sensitive values and fails is logged with its stack trace and every exception's class, every message removed, since a library may quote the secret in one; its status is the one any action's failure gets. A `FormActionException` keeps its own message: the action writes it |
| Uploads | never received: a sensitive type is never `fmdbmix:fileField` (decision D4). On a type that declares both, the pipeline drops the uploads of the field before the dispatch, so no action receives them, not even one that opts in. `FormFieldMetadataCollector` logs one warning per such type |
| Browser (formidable-elements) | `LogicAwareRender` writes `data-fmdb-sensitive="true"` on the wrapper of a sensitive field, and the browser recognises a secret by that attribute or by a `type="password"` control. The password renders as a plain `<input type="password">` with no default value. After every refused submission, and after a redirect that leaves the page in place (the redirect fallback), the island empties the text controls of a sensitive wrapper and every `type="password"` input; it skips a checkbox, a radio or a button, such as a show/hide toggle. A `${…}` placeholder of a form message prints nothing for a sensitive field |
| A `ContextualFormAction` | only when its `sensitiveFieldsConsumed` returns `SensitiveFields.all()`, in `FormActionContext.sensitiveParameters()` and `sensitiveParameter(name)`; it then owns the duty of never storing, mailing, logging nor returning it ([How to create a form action](../extension/how-to-create-form-action.md#step-6c-receive-sensitive-values)) |

A sensitive value no action consumes is dropped at step 9a, and nothing is logged or shown (decision D3): the drop
is safe by construction, and the warning a form with a password and no consumer deserves belongs to its author, at
edit time.

Two duties stay out of reach of the code, and the guides state them: an extension type that holds a secret must
declare the marker ([third-party fields](../extension/how-to-extend-views-and-elements-from-third-party-module.md)),
and an action or a field action that opts in must keep the value to itself.

### The hold of the uploads

A form can hold its uploads in quarantine until checks qualify them
([ADR 0002](../adr/0002-a-switch-on-the-form-holds-its-uploads-until-release.md)). The contributor turns on the
switch **Hold uploads in quarantine** of the form, which is the mixin `fmdbmix:quarantine`. The switch creates two
lists under the form, and the form then has three:

| List | Child of the form | Runs | Receives |
|---|---|---|---|
| Actions on submission | `actions` | In the request. | The values, and never a file. |
| Checks | `qualifiers` | After the request, in the module that holds the uploads. | One held file at a time. |
| Actions after release | `deferredActions` | Once a submission is released. | The values and the released files. |

Step 12 reads the switch once, before it runs the first action, and then decides who receives the uploads:

| The form and the submission | Who receives the uploads |
|---|---|
| The switch is off, and `uploadsRequireQuarantine=false`, which is the default | Every action of `actions`, as before. |
| The switch is off, and `uploadsRequireQuarantine=true` | No action. The pipeline logs one warning for a submission that carries an upload. |
| The switch is on, and the submission carries an upload | The `SubmissionHold` service, once the actions of `actions` ran with no file. |
| The switch is on, the submission carries an upload, and no `SubmissionHold` service is installed | Nobody. The pipeline refuses the submission with FMDB-018 before it runs an action. |
| The switch is on, the submission carries an upload, and the `SubmissionHold` service takes no submission of the form | Nobody. The pipeline refuses the submission with FMDB-018 before it runs an action. |
| The switch is on, and the submission carries no upload | Nobody. The actions of `deferredActions` run in the request, after the actions of `actions`. |

- No action of `actions` receives an upload of a form with the switch on, whatever its place in the list and
  whatever its code declares.
- The upload of a sensitive field still reaches nobody, the hold included (decision D4). A submission whose only
  upload is the one of a sensitive field is not held.
- The values of the fields are not held back: the actions of `actions` receive the public values, as before.
- In read-only maintenance, a form with the switch on answers FMDB-014, whatever its actions
  ([Read-only maintenance mode](#read-only-maintenance-mode)).
- `uploadsRequireQuarantine` is a setting of `org.jahia.modules.formidable.uploads.cfg`, for every form of the
  platform ([Configuration files](../administration/configuration.md#a-mandatory-quarantine)).

#### The hold service

The engine ships no hold. An extension module registers a `SubmissionHold` OSGi service, and the engine binds the
one with the highest service ranking.
[ADR 0003](../adr/0003-jahia-ships-the-quarantine-hold-as-an-optional-module.md) decides that Jahia ships one such
module. That module is `formidable-quarantine`, which [Quarantine of the uploads](quarantine.md) designs. The service receives a `HeldSubmission`: the identifier of the form, the key
of its site, the locale, the public values, the sensitive values, the uploads, and the `SubmissionOrigin`.

- `admit` says whether the hold takes a submission of the form. The pipeline calls it before the first action of
  `actions`, and refuses the submission with FMDB-018 when it throws, so nothing is stored and nothing is sent. Its
  default takes every form. A hold that hands some forms to another hold passes the call to that hold too.
- `hold` stores the submission and returns. The request waits for the call, so no check runs in it.
- The hold keeps the bytes where no reader, no parser and no action reaches them until every check passed them,
  or until a manager with an explicit permission releases them. The engine cannot enforce that duty.
- A hold can also let a reviewer with an explicit permission download a file under review
  ([File access by a reviewer](quarantine.md#file-access-by-a-reviewer)).
- The sensitive values wait with the others, because the actions that consume them run after release. The hold
  returns them through no read API, and deletes them when the submission is released or rejected.
- A hold that fails refuses the submission with FMDB-018, once the actions of `actions` ran. The engine removes the
  text of an exception that the hold did not write, because the hold was handed every value.

#### The actions after release

A hold releases a submission through the `DeferredActions` service of the engine, with the files that the checks
passed. The service runs the nodes of `deferredActions` in order, through the dispatch of step 12. The sensitive
values reach only the action that opts in, and a contextual action receives its context.

Three things differ from a request, because the HTTP request is gone:

- The request that an action receives is a stand-in. It answers the three values of `SubmissionOrigin`: the `lang`
  parameter, the `Referer` header and the `X-Formidable-Time-Zone` header. Any other call throws
  `DetachedRequestException`, and so does any call on the response.
- The session of the visitor is `null`.
- The result of a contextual action, a redirect or a message, is dropped.

The second list receives the same stand-in when it runs in the request, so an action behaves the same at both
moments.

- The `deferredActions` list accepts only a node whose type declares `fmdbmix:deferrableAction`. The developer of
  a type declares the marker, and content cannot. Save to JCR, the two e-mail actions and the forward action
  declare it, and the redirect action does not.
- A node of the list without the marker refuses the whole run, before the first action. The repository refuses to
  create such a node, so the node was written around the repository. Step 12 reads the list for a held submission
  too, so the pipeline refuses such a list at intake, with FMDB-012.
- A form with no `deferredActions` list refuses the run too. The contributor turned the switch off after the
  submission was held, and a run of no action would read as a release that delivered the files.
- A failure stops the run. `DeferredActionException` carries the index of the action that failed, and
  `DeferredActions#run` takes the index to resume from, so a resumed run repeats no action. The service calls a
  checkpoint after each action, which the hold records. A checkpoint that fails stops the run, and the exception
  then carries the index of the next action.
- An index names a place in the list as the list stands when the run starts. A resumed run on a list that the
  contributor reordered runs the action that now stands at that place.


### Response enrichers

Once every action succeeded, the servlet asks the `SubmissionResponseEnricher` OSGi services
(engine `api` package) for entries to add to the `200` body, next to `success`. Each receives an
`AcceptedSubmission` — the live form node, its site key, the locale and a snapshot of the validated
parameters (declared, non-file fields) — and answers a map of top-level keys. An enricher never
fails a submission: an exception is logged and its entries left out; the keys the servlet writes
(`success`, `errorCode`, `actionsCompleted`, `actionsTotal`, `messages`, `redirect`, `userMessage`, `upload`) cannot be
overwritten; a rejected submission is never enriched. The jExperience module contributes its `jexperience` block
this way. See [How to enrich the submission response](../extension/how-to-enrich-the-submission-response.md).

### Contextual actions: the response, a redirect, a message for the visitor

A plain `FormAction` receives five arguments and returns nothing: it cannot touch the response nor tell the
browser what to do next. A `ContextualFormAction` (engine `api` package, same OSGi registration:
`@Component(service = FormAction.class)`) is handed one `FormActionContext` and returns a `FormActionResult`:

| Part | What it carries |
|---|---|
| `FormActionContext` | the action node and the form (one system session), the request, the **response** (to set a cookie; never to write the body), the visitor's session at submission time, the submission's `locale` and the form's `siteKey`, the public `parameters`, the `sensitiveParameters` (empty unless the action opts in, see [Sensitive fields](#sensitive-fields)), the validated `files` |
| `FormActionResult` | a redirect of one of two kinds, `redirectPath` (`redirectTo(path)`) or `redirectUrl` (`redirectToUrl(url)`), and/or a `message` (plain text, already translated) for the browser; `FormActionResult.none()` for nothing |

The request reaches the engine through the platform's `/modules` bridge, so `request.getContextPath()` is
`<context>/modules`. An action builds from `Jahia.getContextPath()`, never from the request: a page path is
`Jahia.getContextPath() + path`, and a cookie path is `Jahia.getContextPath()`, or `/` when it is empty. A cookie set
without a path is scoped to the engine's servlet and never reaches the site's pages.

The pipeline keeps the **first redirect, of either kind, and the first message** in action-list order. Each kind of
redirect has its own rule (`RedirectTargets`), and a target its rule refuses is dropped with a warning and never
reaches the browser:

| Kind | Rule | For |
|---|---|---|
| `redirectTo(path)` | `sameOriginPath`: one leading slash, no scheme, no authority | any target, one computed from the request included |
| `redirectToUrl(url)` | `httpUrl`: an absolute `http` or `https` URL with a host and no user info | a URL read from the configuration only: from the request, it would be an open redirect |

Both rules refuse a target longer than 2048 characters and one holding a backslash, a control character, any space
or line separator, or an invisible format character such as U+FEFF. The path rule checks the origin, not the site: a
path of another site served by this server passes. After the authority, both rules percent-encode what
`java.net.URI` refuses and a browser accepts, as the browser would: `" < > [ ] ^ ` { | }`, a `%` not followed by two
hexadecimal digits, and a `#` inside the fragment. `?q=a|b` is sent as `?q=a%7Cb`. The URL rule also refuses a port
above 65535 or one that is not a number. The island's check agrees with both rules on one list of cases,
`formidable-engine/src/test/resources/redirect-targets.json`, which the tests of both sides read.

The servlet writes the redirect, of either kind, as `redirect` and the message as `userMessage` (HTML-escaped) in the
`200` body, after the enrichers, which cannot take these keys. A rejected submission carries neither.

The island fires `formidable:submitted`, with `{formId, response, waitUntil}` as detail. A listener that sends a
request the page must not cancel, such as the jExperience form event, hands a promise to `waitUntil(promise)`
during the dispatch; a call after the dispatch is ignored. Then:

- with a `redirect` it checked again with the same rules and forbidden characters (`isSameOriginPath`,
  `isHttpUrl`), it waits for the promises handed to `waitUntil` to settle, fulfilled or rejected, for 1 second at
  most, then navigates there with `location.assign` in a task of its own, without the minimum feedback pause. The
  redirect replaces the success message, `userMessage` included, and the spinner stays during the wait.
  - A target that only changes the fragment ends at once as a submission without redirect: the success message,
    the form reset.
  - A page the browser restores from its back-forward cache ends the same way.
  - Otherwise the spinner stays for up to 3 seconds. A page the navigation leaves in place that long (a target that
    answers with a download) shows the success message and stops the spinner, but keeps the form as it is: no
    reset, no `formidable:reset`, no return to the first step. The timer cannot tell a download from a next page
    slow to answer, so it undoes nothing that page would show;
- without one, it waits for the rest of the minimum feedback pause, shows `userMessage` instead of the form's
  submission message when there is one, and resets the form.

A failure of a contextual action is the opaque `FMDB-008`, as for a plain action.

> **DoS mitigation (defence in depth):**
- Gate 0: cross-origin requests are rejected before the multipart pipeline starts
> - Step 3: oversized requests are rejected early when a `Content-Length` header is present — 0 byte read
> - Step 7: invalid CAPTCHA token → rejected before any file data is read
> - Step 8: field whitelist built before parsing — undeclared fields never touch memory or disk
> - Steps 4–8 are all O(1) or cheap JCR lookups; the network stream is only read at step 9

`guardContentLength` is an optimization, not the definitive size limit. When a client submits
the request with `Transfer-Encoding: chunked`, `getContentLengthLong()` returns `-1`, so step 3
cannot reject the request before the body is read. In that case the authoritative request-size
enforcement still happens at step 9, where the parser aborts a body over `uploadMaxRequestSizeBytes`
while it streams. Both cases answer `FMDB-003` with HTTP 413.

### Routing query params and security header

| Transport | Value | Set by |
|---|---|---|
| `fid` query param | JCR identifier (UUID) of the `fmdb:form` node | `default.server.tsx` |
| `lang` query param | BCP 47 language tag (e.g. `en`, `fr`) | `default.server.tsx` |
| `X-Formidable-Captcha-Token` header | CAPTCHA token — only when CAPTCHA protection is enabled on the form | `useFormSubmission.ts` at submit time |
| `X-Formidable-Logic-State` header | One base64 declaration of the provider state (JS variables, URL params, cookies) the browser evaluated its logic rules against — lets the server evaluate provider rules coherently | `useFormSubmission.ts` at submit time |
| `X-Formidable-Time-Zone` header | The browser's time zone (an IANA id such as `Europe/Paris`), stored on the submission when it names a zone the platform knows — the results tell where a typed date-time applies | `useFormSubmission.ts` at submit time |

No hidden `<input>` fields are injected into the form body for routing.
The hidden field the CAPTCHA widget injects (the provider's `captchaTokenField`, read from
the configuration) is deleted from `FormData` by the submit hook before submission — it is
never in the body, and the effective token is sent in the `X-Formidable-Captcha-Token` header.

Submissions are always processed against the `live` workspace.
Edit and preview modes disable the submit button server-side; any bypass attempt receives
a 400 (`FMDB-004`) because the node will not be found in `live`.

---

## Security mixins on `fmdb:form`

| Mixin | Effect |
|---|---|
| `fmdbmix:captcha` | Author-facing wrapper mixin on `fmdb:form`; enables the engine-owned `fmdbmix:captchaProtectedForm` semantic |
| `fmdbmix:requireAuthentication` | Author-facing wrapper mixin on `fmdb:form`; enables the engine-owned `fmdbmix:authenticatedOnlyForm` semantic |

Both mixins are applied via the Content Editor. Neither requires configuration in JCR properties. Each shows
as one line of the form in edit mode, where nothing else tells a contributor it is on — **Captcha enabled**,
turned into a warning while the instance has no captcha set up, and **Sign-in required** — see
[Class hooks](../styling/class-hooks.md#captcha-and-sign-in-edit-mode).

Internally, the submission pipeline reads `fmdbmix:captchaProtectedForm` and
`fmdbmix:authenticatedOnlyForm`.

---

## Read-only maintenance mode

When the platform is switched to Read Only or Full Read Only, JCR writes are rejected at the
repository level. Formidable handles this natively for forms whose actions persist data:

- **Scoping is per action type.** An action type carrying the `fmdbmix:readOnlyCompatibleAction`
  mixin declares "I never write to the repository, I can run while the platform is read-only".
  The built-in email and forward actions carry it; `fmdb:save2jcrAction` does not. The polarity
  is deliberately inverted: an action type **without** the mixin — including any third-party
  action that never considered read-only mode — is presumed to write and blocks its form during
  maintenance. Worst case an unaffected form is over-blocked; a submission is never lost.
- **A form that holds its uploads writes.** A form with the switch `fmdbmix:quarantine` on is
  presumed to write, whatever its actions, because the hold stores a submission with an upload
  ([The hold of the uploads](#the-hold-of-the-uploads)).
- **Render time (UX layer):** `default.server.tsx` reads the platform state (`SettingsBean`)
  and the form's action nodes. A repository-writing form in live renders as the maintenance
  message alone — the form markup is not emitted at all, no island is mounted — and the
  fragment gets a short cache TTL (60s) so the message does not outlive the maintenance
  window. Edit/preview rendering is unaffected.
- **Submit time (correctness boundary):** pipeline step 5 (`verifyPlatformWritable`) rejects
  the submission with `FMDB-014` (HTTP 503) before authentication, CAPTCHA, or any byte of the
  body is processed — and before any action side effect (no notification email for a submission
  that will never be saved). This covers cached fragments and the window where the mode is
  switched between render and submit.
- **Runtime safety net:** the mixin is a contract, not a proof. If an undeclared action still
  writes (lying or outdated third-party action, mode switched mid-request), the repository's
  own read-only rejection is detected in the failure cause chain and mapped to `FMDB-014`
  instead of the generic `FMDB-008`.

The maintenance message is a contributor property (`maintenanceMessage` on `fmdbmix:responses`,
**Response Messages** tab, after the error message): a localized rich text pre-filled from the
module resource bundle (`maintenanceMessage.default`), so contributors can reword it per form.
The client maps `FMDB-014` to the same message, never to the generic error banner — forms
created before the property existed fall back to the bundled text
(`fmdb_form.maintenanceUnavailable`). Forms whose actions all carry the mixin (e.g. email-only
forms) keep working normally during maintenance, unless they hold their uploads.

---

## Trust model

The submission pipeline resolves the target form node with the current user's `live` JCR session, so normal
read permissions on the form still apply at form-resolution time. Once the form has been resolved and validated,
the configured actions execute under a system session. This is intentional: Guest and low-privilege users must
still be able to trigger server-side effects such as sending emails or saving submissions. The trust boundary is
therefore the form configuration itself: contributors who can configure a form and its action list are treated as
trusted actors, because the runtime will execute those configured actions with elevated JCR privileges.

---

## CSRF and cross-origin protection

The single CSRF control on every submission — guest or authenticated — is the
`formidable-submit` Jahia Security Filter scope, auto-applied for `origin: hosted`:
requests that do not present a same-origin `Origin` or `Referer` never reach the
multipart pipeline.

**Jahia CSRFGuard does not protect this endpoint.** It briefly did (an early config
extended `urlPatterns` to the servlet path), but jahia-csrf-guard 4.3 started enforcing
the token on authenticated sessions and rejected every logged-in submission — the page
never carries a token for this XHR. The module therefore ships the opposite
configuration, and it is the one in force (#200):

```
META-INF/configurations/org.jahia.modules.jahiacsrfguard-formidable.cfg
  whitelist = /modules/formidable-engine/form-submit*
```

An authenticated submission thus carries no second, non-forgeable credential: the
same-origin gate is the whole CSRF posture, for guests and authenticated visitors alike.

### Protection matrix

| Form configuration | Protection that applies | Residual risk |
|---|---|---|
| Guest form without CAPTCHA | `formidable-submit` Security Filter only (`origin: hosted`) | Relies solely on the browser-supplied same-origin `Origin` / `Referer` signal enforced by the Security Filter |
| Guest form with `fmdbmix:captcha` | `formidable-submit` Security Filter + CAPTCHA token validation | The CAPTCHA token adds a second non-replayable credential tied to the hosting page |
| Authenticated form without CAPTCHA | `formidable-submit` Security Filter only — CSRFGuard whitelists this path | Same as the guest row: the origin signal is the only CSRF control |
| Authenticated form with `fmdbmix:captcha` | `formidable-submit` Security Filter + CAPTCHA token validation | CAPTCHA is defence in depth, not the primary CSRF control |

### Why CSRFGuard is not part of this posture

Guest pages must stay CDN-cacheable, so a per-session token cannot be injected into
cached HTML — guest traffic could never rely on CSRFGuard. For authenticated visitors,
CSRFGuard 4.3 enforced a token this XHR never carries and blocked every legitimate
submission, so the module whitelists the endpoint instead of shipping a protection that
only rejected honest use.

Forms using `fmdbmix:captcha` add another barrier: the wrapper enables the
engine-owned `fmdbmix:captchaProtectedForm` semantic, and the CAPTCHA token is a
non-replayable credential tied to the hosting page. This is defence in depth, not the
primary CSRF control.

---

## Field whitelist (step 8 → step 9)

`FormFieldMetadataCollector` walks the `fields` child node (`fmdb:fieldList`) of the
`fmdb:form`, recursing through the containers (`fmdb:step`, `fmdb:fieldset`), and builds:

- `Map<String, FieldInfo> fieldInfos` — one record per declared field: the JCR node type,
  the semantic flags (choice, file, email, date, datetime-local, color, number, boolean),
  the allowed choice values (plus a `choicesUnresolvable` flag when a source cannot
  deliver), the file accept types and the `FieldConstraints` (required, minLength,
  maxLength, pattern, minDate, maxDate, minNumber, maxNumber)
- `Map<String, List<ConditionalLogicRule>> fieldLogicRules` — the parsed logic rules, per
  field and per conditional container
- `Map<String, String> logicIdToFieldName` — resolves a rule's stored source reference to
  the source field's current name
- `Map<String, Set<String>> fieldParentContainers` — each field's (and nested conditional
  container's) direct conditional containers, which the server evaluator walks so a field
  inherits every enclosing verdict

The declared field names (the keys of `fieldInfos`) are the whitelist.

During `parseAll()`, any multipart item whose field name is absent from `allowedNames` is
**skipped without reading its content**. The Commons FileUpload iterator advances past
undeclared items automatically.

This prevents:
- Injection of arbitrary fields into forwarded data
- Exploitation of `${fieldName}` interpolation in email templates
- Storage or processing of data the form was not designed to collect

---

## Input validation (step 9)

`FormDataParser` validates every text field before it enters the pipeline:

Dispatch is on the semantic **mixins**, not on a list of node type names: a custom field
type carrying `fmdbmix:choiceField` gets the same control as the built-in ones.

| Field category | Control |
|---|---|
| Choice fields (`fmdbmix:choiceField` — select, radio, checkbox, …) | Value checked against the allowed set; rejected if not in it. Manual options are read from the site's default language; sourced/category/content options are **re-resolved live** at validation time, and a source that cannot deliver rejects the submission (FMDB-010) rather than accepting anything |
| Typed fields (`email`, `date`, `datetime-local`, `color` mixins) | Format validated with a strict regex |
| Number and boolean fields (`fmdbmix:numberField`, `fmdbmix:booleanField`) | Numeric parse with `minNumber`/`maxNumber` bounds; boolean literal check |
| All text fields | `FieldConstraints` applied: required, minLength, maxLength, pattern, minDate, maxDate, minNumber, maxNumber |

Required fields that are legitimately absent from the multipart body (e.g. unchecked
checkbox) are detected at step 11 (`validateRequired`) after parsing, rather than during
parsing.

Plain-text values are preserved as submitted. XSS protection is applied at each output sink
by escaping for the target context, not by mutating input during parsing.

`FormDataParser.ParseException` carries an explicit failure type, which `FormSubmissionPipeline` maps to an API
code:

| Failure type | Cause | Code |
|---|---|---|
| `VALIDATION` | Submitted data that a validation rule refuses, a file type included | `FMDB-010` |
| `TECHNICAL` | A broken or unreadable multipart stream, with no limit involved | `FMDB-007` |
| `CONFIGURATION` | Invalid server-side validation metadata or form configuration | `FMDB-500` |
| `FILE_TOO_LARGE` | A file over the effective size limit of its field, or a part over `uploadMaxFileSizeBytes` | `FMDB-019` |
| `REQUEST_TOO_LARGE` | A streamed body over `uploadMaxRequestSizeBytes` | `FMDB-003` |
| `TOO_MANY_FILES_IN_FIELD` | More files in one field than its effective count, one when **Multiple files** is off | `FMDB-020` |
| `TOO_MANY_FILES_IN_REQUEST` | More files than `uploadMaxFileCount` | `FMDB-021` |
| `TOO_MANY_PARTS` | More parts than `uploadMaxPartCount` | `FMDB-022` |

commons-fileupload reports a size limit as the cause of an `IOException` that the stream of a part throws, or as
the exception itself when the iterator moves to the next part. The parser reads the cause in both places. An
upload refusal carries the field, the file name as sent and the limit, which the servlet writes as the `upload`
object of the answer ([Formidable Error Codes](../administration/error-codes.md)). The log line names the field
and the limit, never the file name. A part that declares its own size over the limit is refused before the field
whitelist runs, so the refusal names its field only when the form declares it.

A failure of the server itself while it handles a part, such as a runtime error of the type detection, is no parse
failure: the servlet answers `FMDB-500` and logs its stack trace. What the client sent stays a broken stream
(`FMDB-007`): a runtime error of commons-fileupload while it reads the headers of a part, such as a nested
multipart part with no boundary, and a file name that it refuses, such as one that holds a NUL character.

A file field can lower the server's size and count limits with its own settings. Step 8 reads them with the field,
and step 9 takes the lower of each setting and the server limit, read at that moment, so a setting saved before an
administrator lowered the server limit gives way to it. The request count comes before the field count. The field's
view hands the same effective limits to the browser, and the save of the field refuses a setting above the server
limit ([Upload limits of a file field](../administration/configuration.md#upload-limits-of-a-file-field)).

---

## Field actions (step 11b)

A field may carry actions of its own — checks of its value against something the browser cannot know,
an external provider or a business rule ([Field actions](field-actions.md)). The browser asks for them
while the form is being filled (`/modules/formidable-engine/field-action`); the pipeline runs the
**blocking** ones again here, after `validateRequired` and before any form action, on every non-blank
value of the fields the visitor answered and the logic shows. The dispatcher is the same as the endpoint's,
the verdict cache too,
so the honest browser's second run costs no second provider call. The first refusal ends the submission
with `FMDB-015` and a `messages` array the browser anchors on the field; `messages` is a key of the
servlet, reserved from the response enrichers like `success` and `errorCode`.

On a sensitive field an action whose registered Java type does not opt in never runs. A type no deployed module
registers is an unavailable check, as on any field. The others run on the value of the sensitive map, never cached by
it ([Sensitive fields](#sensitive-fields)).

---

## Output escaping (step 12 — email actions)

`FieldEscaper` centralises output escaping:

| Method | Context |
|---|---|
| `html(value)` | Escapes a value for safe insertion into HTML element content — used in HTML email body |
| `headerSafe(value)` | Strips `\r`, `\n`, `\t` and trims — applied to `to` and `subject` headers |
| `plainText(value)` | Null-safe passthrough — used in plain-text email body |

---

## File upload security (FormDataParser.parseAll)

All file parts pass through `FormDataParser` which enforces the following controls in order:

| # | Control | Implementation |
|---|---|---|
| 1 | Total request size limit | `uploadMaxRequestSizeBytes`, enforced while the body streams; `FMDB-003` |
| 2 | Field whitelist | Undeclared fields skipped before any read, unless the part declares its own size over `uploadMaxFileSizeBytes`, which step 4 refuses first with no field named |
| 3 | Part and file count limits (CVE-2023-24998) | Every part, of any field, declared or not, is counted at its header before any read; past `uploadMaxPartCount`, `FMDB-022`. Each file part with a name in a declared file field is counted before its content is read, in total and per field; a part with no name counts at its first byte, and is no file without one; past `uploadMaxFileCount`, `FMDB-021`, then past the effective count of the field, `FMDB-020`. The file count limit of commons-fileupload is not used: version 1.6.0 applies it only when it parses the whole request at once, never while the request streams |
| 4 | Per-part size limit | `uploadMaxFileSizeBytes`, and the effective limit of the file field, both enforced while the part streams; `FMDB-019` with the limit that applied |
| 5 | Filename sanitisation | Filename normalized with Jahia's standard JCR node-name escaping rules; blank results fall back to `upload` |
| 6 | MIME type detection | Apache Tika, from the content alone: the client-supplied `Content-Type` and the file name give no hint. A field whose types hold `*/*` skips the check of step 7, and its file is stored with the type that Tika reads from the content and the name together |
| 7 | Allowed types | The field's `accept` values restricted to the configuration's `uploadAllowedTypes` (a value no longer listed is dropped; the warning naming it comes from the field's view, which names the node), or the whole list when the field declares none; an empty result refuses every file. The content and the last extension must then both match those types, and `*/*` skips the check. Rejections at this step are validation failures (`FMDB-010`), with the field and the file name in the answer ([Allowed file types](../administration/configuration.md#allowed-file-types)) |

**One table of file types: Apache Tika's.** The same registry that detects a file's real type (step 6)
describes every type the field and the editor show — no table of the module maps a type to its extensions or
its name. The configuration's `uploadAllowedTypes` is read once into MIME types (an extension such as `docx`
resolved by Tika, an alias such as `audio/x-wav` normalised to the type Tika detects, `audio/vnd.wave`,
`UploadsConfigService`), and `AllowedTypes` (engine, `files/`) is the one reading of what a
field accepts, shared by the parser (step 7) and the field's view, so the visitor is never offered a type the
server refuses. `FileTypeService` (engine, `files/`, reached by the file field's view by its class name) takes the
field's node — the view hands `currentNode` over, no JavaScript array crosses into Java — and returns the types
the field accepts; for each, the extensions shown to the visitor and the ones a file is recognised by when the
browser gives no type (all of the type's: `.jpg`, `.jpeg`, `.jpe`…). The shown extension is Tika's preferred one
unless it is no abbreviation of the type's acronym while the acronym is an extension of the type too: `audio/mpeg`
prefers `.mpga`, known as MP3, shown `.mp3`; `image/jpeg` keeps `.jpg` (seven types of Tika 3.3.2's registry are
examined; MP3 and MOBI change). The island lists the shown extensions, builds the `accept` attribute from the types and every
recognised extension — so the picker offers `.mov` for `video/quicktime`, whose preferred extension is `.qt` — and
checks each file before sending: no type left means no file, and a message says the field accepts none. The
island checks the effective limits of the field too, at each selection: the size of each file, then the number of
files with the ones the field already keeps. It drops a file that breaks a type or a limit, keeps the others, and
says what it dropped; a field left with no file blocks the submission ([What the visitor reads](#what-the-visitor-reads)).
The view's fragment is cached on the node alone: after a change of the list or of a server limit, a page already
rendered keeps the former ones until the site's cache is flushed — the server applies the new ones at once, and its
refusal has a message of its own. Without
the engine's service the field restricts nothing on the client; the server checks anyway. In the editor, the
`formidableMimeTypes` choicelist labels each allowed type with the wording of the declaring module's bundle
where it has one (`fmdb_inputFile.accept.<mime/type>`, translated) and otherwise with a label computed from
Tika — the type's acronym or shown extension in capitals, then the extension: "PDF (.pdf)", "WEBP (.webp)"; a
wildcard or a type Tika does not know is labelled by the type itself (`image/*`), so two of them never share a
label. A type an administrator adds to `uploadAllowedTypes` therefore needs no code and no bundle entry, and its
label is the same in every language. Tika's own descriptions are not used: six of the seventeen default types
have none (`image/webp`, `text/plain`, `text/csv`, `video/mp4`, `video/webm`, `video/x-matroska`) and the others
read as a specification ("OpenDocument v1.0: Text document"). The choicelist no longer chains Jahia's
`resourceBundle` initializer, which builds its key from the current label rather than the value.

Limits and the allowed types are configured in `org.jahia.modules.formidable.uploads.cfg` (`UploadsConfigService`,
[Allowed file types](../administration/configuration.md#allowed-file-types)),
one of the five theme files the module ships, every setting at its default: how the files are deployed, edited
and carried over from the single file of earlier builds is in [Configuration files](../administration/configuration.md).

### Why the parser detects the type from the content alone

The parser detects the type with Apache Tika from the content alone, and reads the last extension of the name apart. With the
name as a hint, Tika let a name decide when the content told nothing: random bytes named `test.exe.pdf` were
detected as `application/pdf`. A real PDF named `test.pdf.exe` was accepted too, because no step read the
extension.

Content-only detection is less precise for some formats, and the extension gives the precision back:

| File | Detected from the content | Kind taken from the extension |
|---|---|---|
| `sample.csv` | `text/plain` | `text/csv` |
| `cats.mkv` | `application/x-matroska` | `video/x-matroska` |
| A WebM video | `application/x-matroska` | `video/webm` |
| An MP4 of the `isom` brand | `video/quicktime` | `video/mp4` |
| A docx or an xlsx | `application/x-tika-ooxml` | The Word or Excel type |
| A doc or an xls | `application/x-tika-msoffice` | The Word or Excel type |

The check takes the kind from the extension only when Tika's registry declares it a specialization of the
detected family. The file is then stored with the MIME type of the kind.

### Uploaded file lifecycle and temporary-file handling

`FormDataParser` does **not** create temporary files on disk for uploaded parts, and therefore
does not perform any explicit temp-file cleanup after processing.

More precisely:

- It uses the **streaming API** from Commons FileUpload: `ServletFileUpload#getItemIterator(req)`.
- For each file part, it opens the part stream and reads it into a `byte[]` up to the effective limit of its field,
  at most 2,147,483,638 bytes. Past that limit, it closes the request body before the part stream, so that the
  rest of the file is not read, and refuses the file.
- It then stores the uploaded content in the `FormFile` record as `byte[] data`, not as a `File`
  handle or a disk-backed `FileItem`.

As a consequence:

- there is **no `DiskFileItemFactory`** in this flow
- there is **no spool-to-`/tmp` step** performed by `FormDataParser`
- there is **nothing to delete on disk** from `FormDataParser` itself

After parsing, the validated uploads remain in memory as `List<FormFile>` and are converted
to the SPI-level `List<SubmittedFile>`. On a form with the switch off, and with the default
`uploadsRequireQuarantine=false`, that list goes to each `FormAction` of the form.
[The hold of the uploads](#the-hold-of-the-uploads) states who receives it in the other cases.

Actions that need uploaded files reuse that in-memory list:

- `SendEmailContentFormAction` reads the submitted files list and, when enabled, attaches the
  in-memory `byte[]` payloads to the outgoing email
- `ForwardSubmissionFormAction` reads the same submitted files list and rebuilds a new
  `multipart/form-data` request body in memory before POSTing it to the configured target

Those actions do not manipulate temporary files on disk either.

Because upload payloads stay in memory for the lifetime of the submission, operators should
cap concurrent access to the submit endpoint at the reverse-proxy or ingress layer so worst-case
heap pressure remains bounded under large-file workloads.

> **Operational note:** if temporary upload files are observed under the servlet container's
> temp directory, they are not created by `FormDataParser` itself. They would have to come from
> another layer such as the servlet container, an upstream filter, or a different multipart
> handling path.

---

## CAPTCHA

| Condition | Behaviour |
|---|---|
| `fmdbmix:captcha` mixin present on the form | Wrapper resolves to `fmdbmix:captchaProtectedForm`; token verified at step 7 before any file data is read |
| `fmdbmix:captcha` mixin absent | No CAPTCHA semantic on the form; pipeline continues |

CAPTCHA configuration is read from `org.jahia.modules.formidable.captcha.cfg` — not stored in JCR:
`captchaSiteKey`, `captchaSecretKey`, `captchaScriptUrl`, `captchaVerifyUrl`, the two
provider-specific names `captchaWidgetVar` (the global object the provider script exposes) and
`captchaTokenField` (the hidden field the widget injects), and the timeouts
`captchaHttpConnectTimeoutSeconds` / `captchaHttpRequestTimeoutSeconds` — the connect one doubles
as the client's wait budget for the widget API to appear. `CaptchaRenderFilter` hands the site key,
the script URL, the two provider names and that budget to the form view as request attributes, so
the client never hardcodes a provider.

The CAPTCHA widget injects a hidden field into the DOM, but the submit hook removes it
(`formData.delete(tokenField)`) before submission and sends the token through the
`X-Formidable-Captcha-Token` header instead. The token never appears in the request body.
The per-provider field names and verification endpoints are listed in
[captcha-server-side-validation.md](../administration/captcha-server-side-validation.md).

---

## Action nodes (`fmdb:actionList`)

Every `fmdb:form` has an autocreated `actions` child node of type `fmdb:actionList`. The
contributor adds action nodes inside via the Content Editor, or from the actions zone the
Page Builder shows under a form placed on a page (edit mode only: the zone lists the actions
in their execution order, warns when there is none, and carries the list's **New Form Action**
button — see `docs/styling/README.md`, "Form actions zone"). Actions are executed in the order they
appear in the list.

| Node type | Description |
|---|---|
| `fmdb:save2jcrAction` | Saves form data as JCR child nodes under `formidable-results` (see `docs/architecture/save-to-jcr.md`) |
| `fmdb:emailNotificationAction` | Sends a notification email via Jahia `MailService`; `${fieldName}` interpolation in subject and body; headers normalized and HTML body escaped. The addresses are parsed strict before the send, as the mail service parses them later on its queue (`EmailAddresses`): a `to` entry it would refuse is left out and logged against the action, the message goes to the others; a `from` it would refuse gives way to the default sender; with no valid recipient nothing is sent, logged, and the submission goes on — a typo costs an e-mail, never a submission |
| `fmdb:emailContentAction` | Sends the submitted form content by email; may optionally attach validated uploaded files. The same handling of the addresses |
| `fmdb:forwardAction` | Forwards declared form fields + pre-parsed files to a target endpoint resolved from config by ID |

### forwardAction — target registry

The target URL is never stored in JCR. The contributor picks a `targetId` from a choicelist
populated by `FormidableForwardTargetsInitializer`. The available targets are defined by an
administrator, one file per target in `karaf/etc/` — a configuration of the factory
`org.jahia.modules.formidable.formActions.target` ([Configuration files](../administration/configuration.md#the-lists-one-file-per-entry)),
each read by a `ForwardTargetComponent` that `FormActionsConfigService` aggregates:

```properties
# karaf/etc/org.jahia.modules.formidable.formActions.target-salesforce-prod.cfg
id=salesforce-prod
label=Salesforce Prod
url=https://api.salesforce.com/services/
```

A development target is a file with `development=true`; it only accepts plain HTTP on `localhost`
and `host.docker.internal`, and it is honoured only while `enableDevForwardTargets=true` in
`org.jahia.modules.formidable.formActions.cfg`:

```properties
# karaf/etc/org.jahia.modules.formidable.formActions.target-localhost.cfg
id=localhost
label=Localhost
url=http://host.docker.internal:3000
development=true
```

That one is the file the samples module ships. A target file that describes nothing usable — no id,
no URL, a standard target without HTTPS or with credentials in its URL, a development URL on another host — is logged
with its id and the reason and offered to no one.

`FormActionsConfigService.resolveForwardTarget(targetId)` returns an `Optional`, empty for an
unknown ID — the forward action then fails the submission as a configuration error. This
design prevents SSRF: contributors can only reach pre-approved endpoints.

To add a new action type, see `AGENTS.md` → *Form action pipeline*.

---

## Error responses

Failed submissions return `{ "success": false, "errorCode": "FMDB-XXX" }`, plus
`actionsCompleted` / `actionsTotal` when the failure happened inside the action pipeline —
the client shows that progress under the error message. An upload refusal also carries the `upload` object.
Detailed reasons are written to server logs only. See `docs/administration/error-codes.md` for the full glossary.

### What the visitor reads

The island shows most refusals as the form's error message, with the code under it. A refusal that names a field
goes under that field, which takes the focus. An upload refusal gets a sentence of its own, built from its `upload`
object, because the visitor can act on it:

| Code | Where | What it says |
|---|---|---|
| `FMDB-019` | Under the file field, when the form shows it; else above the form | The file's name and the limit, in the visitor's units, in the field's own size message when the editor wrote one. Without a file name (a text value over the limit), the line of `FMDB-022` |
| `FMDB-020` | Under the file field, when the form shows it; else above the form | The number of files the field takes, in the field's own count message when the editor wrote one, else in the sentence of `FMDB-021` |
| `FMDB-010` with an `upload` object | Under the file field, when the form shows it; else above the form | The file's name and the formats of the field, or the name alone when the field restricts no type in the browser or the form does not show it. On a field that accepts no type, "This field accepts no file.", without the name |
| `FMDB-021` | Above the form | The number of files the request takes |
| `FMDB-003` | Above the form | That the files are too large together |
| `FMDB-022` | Above the form | That the form sent too much data, and to remove some files or text |

A refusal under a file field blocks the submission until the visitor changes the files of the field, as the
browser's own check does. A refusal that names a file holds while that file is still selected. The file name comes back from the request, so the island shows it as text. The default
sentences, and the ones of the browser's check, are in the locales of `formidable-elements`.

---

## Edit / Preview mode

`default.server.tsx` passes `isSubmitDisabled = true` when
`renderContext.isEditMode() || renderContext.isPreviewMode()`. The submit button is disabled
and shows a tooltip. No request is sent to the servlet.

---

## CSRF

Form submissions use `XMLHttpRequest` (not `fetch`) because Jahia's OWASP CSRFGuard
integrates with `XMLHttpRequest` where it applies. It does not apply here: the module
whitelists `/modules/formidable-engine/form-submit*` in its CSRFGuard configuration, and
the same-origin `formidable-submit` Security Filter is the CSRF control for this endpoint
(see *CSRF and cross-origin protection* above).

---

## Key files

| File | Role |
|---|---|
| `src/hooks/useFormSubmission.ts` | `handleSubmit` — removes the CAPTCHA widget field from `FormData`, sets `X-Formidable-Captcha-Token`, POSTs via XHR |
| `src/components/Form/default.server.tsx` | Builds `submitActionUrl` with `fid` and `lang` query params |
| `formidable-engine/.../servlet/FormSubmitServlet.java` | OSGi entry point — checks `formidable-submit` permission, then delegates to `FormSubmissionPipeline` |
| `formidable-engine/.../servlet/FormSubmissionPipeline.java` | The pipeline, steps 1 to 12 plus 11b (field actions) — all submission logic |
| `formidable-engine/.../servlet/ErrorCode.java` | Error code enum — see `docs/administration/error-codes.md` |
| `formidable-engine/.../servlet/FormDataParser.java` | Secure multipart parser: whitelist, input validation, Tika, allowlist, size + count limits |
| `formidable-engine/.../actions/common/FieldEscaper.java` | Output escaping utility: `html`, `headerSafe`, `plainText` |
| `formidable-engine/.../actions/form/forward/ForwardSubmissionFormAction.java` | Resolves `targetId` via `FormActionsConfigService`; forwards declared fields only |
| `formidable-engine/.../actions/form/email/SendEmailNotificationFormAction.java` | Sends notification email; headers normalized with `headerSafe()`; HTML body escapes values with `html()` |
| `formidable-engine/.../actions/form/email/SendEmailContentFormAction.java` | Sends the submitted form content by email; can optionally attach validated uploaded files, capped by action-level and global upload limits |
| `formidable-engine/.../api/FormAction.java` | Interface implemented by each action type |
| `formidable-engine/.../api/ContextualFormAction.java` | An action with the context and a result; `sensitiveFieldsConsumed(actionNode)`, which returns a `SensitiveFields`, is its opt-in to sensitive values |
| `formidable-engine/.../api/SubmissionHold.java` | The extension point of a module that holds a submission with its uploads; `HeldSubmission` and `SubmissionOrigin` are what it receives |
| `formidable-engine/.../api/DeferredActions.java` | Runs the actions after release of a form for the hold that releases a submission |
| `formidable-engine/.../servlet/DetachedRequest.java` | The stand-ins of the request and of the response that an action receives after release |
| `formidable-engine/.../api/SensitiveFields.java` | The sensitive fields an action reads: `none()`, the default, or `all()`. A final class with a private constructor, so no module builds a selection of its own |
| `formidable-engine/.../config/formactions/FormActionsConfigService.java` | Reads the form actions theme; resolves forward targets by ID (CAPTCHA verification is `CaptchaConfigService.verifyCaptcha`)

---

## Decision log

| Date | Decision | Why |
|---|---|---|
| 2026-11-03 | **D1. Sensitivity is declared by the field type**: `fmdbmix:sensitiveField`, a marker mixin of the engine that a type takes as a supertype, the way it takes a value kind ([formidable#447](https://github.com/Jahia/formidable/issues/447)). There is no property and nothing for an author to tick | It beat a per-field author flag, the one removed on 2026-10-05 ([jExperience decision log](jexperience-integration.md#decision-log)): that flag was too coarse for personal data, and it promised a guarantee nothing enforced. Here the guarantee is the type's and the pipeline's: "secret by nature" (a password) is a property of what the field is, not of how an author configured it. A personal value an author wants kept from jCustomer stays out of scope: the field is not made mappable. A CND cannot forbid a combination of supertypes, so the readers of the conflicting markers check the sensitive one first ("sensitive wins", one warning per conflicting type), and `scripts/check-field-markers.mjs` refuses the combination in this repository |
| 2026-11-03 | **D2. Only code that opts in receives sensitive values, and nothing else gets them**: a form action through the Java method `ContextualFormAction#sensitiveFieldsConsumed(actionNode)`, which returns a closed type, `SensitiveFields.none()` by default or `SensitiveFields.all()`; a field action through `FieldAction#consumesSensitiveValues()`. The pipeline splits the values at step 9a and hands the sensitive map to no one else | It beat a mixin like `fmdbmix:readOnlyCompatibleAction`: a mixin is content-model data that any module's CND, or an override, can attach to someone else's action type, while the capability belongs to the code that handles the secret. `readOnlyCompatibleAction` is a mixin because step 5 decides before any handler is resolved; the sensitive decision is taken at dispatch, with the handler in hand. A closed type rather than a boolean or an open set: a per-field selection can be added as a factory of `SensitiveFields`, with no change to the method nor to the existing actions, and `actionNode` lets the action name what it points at. No module can forge a selection, since the class is final and its constructor private, and a field name that would select nothing cannot be written. Fail-closed by construction: a new action, enricher or log line never sees the value without doing anything |
| 2026-11-03 | **D3. A form whose sensitive field no action consumes is flagged to its author at edit time, never per submission. Deferred: [formidable#447](https://github.com/Jahia/formidable/issues/447) flags nothing** | The value is dropped safely at step 9a, with no warning. A per-submission warning (plain or throttled) reaches an administrator's log after visitors typed passwords for nothing, and is noise on a busy form; refusing the submission would fail every visitor over an authoring mistake. The follow-up is a Page Builder alert modelled on the captcha one: the form view, in edit mode, looks for a field carrying `fmdbmix:sensitiveField` and for an action the engine says consumes it, and draws the alert line when there is none |
| 2026-11-04 | **D4. A sensitive type is never a file field**: `fmdbmix:sensitiveField` and `fmdbmix:fileField` are a forbidden pair, like the pairs of D1. `scripts/check-field-markers.mjs` refuses the pair in this repository, and `FormFieldMetadataCollector` logs one warning per type that declares both. The pipeline drops the uploads of such a type before the dispatch, so no action receives them, not even one that opts in: sensitive wins, fail-closed | The marker is for a secret the visitor types (a password, a one-time code), and no type uploads one today. The other option, a split of the uploads that hands them to the actions that opt in, would add a sensitive-files accessor to `FormActionContext`, with its tests and documentation, for a case nobody asked for. Forbidding the pair keeps the marker's promise true for every type that may declare it; a sensitive upload, if one is ever needed, extends the split additively. Raised in the review of [formidable#478](https://github.com/Jahia/formidable/pull/478) |
