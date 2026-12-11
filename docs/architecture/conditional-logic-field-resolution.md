# Conditional Logic Field Resolution

## Purpose

Describe the persistence and resolution model currently used by Formidable conditional logic.

The current model keeps two representations in sync:

- the authoring payload stored in the multivalue `logics` property
- the repository-side dependency index stored under `logicsSrc`

## Field identity: `fieldKey`

Every form element carrying `fmdbmix:formLogicElement` (fields, fieldsets, steps) owns a
`fieldKey` property: a random UUID string that is its **stable business identity**.

- unlike the JCR UUID, it survives import and copy
- unlike the node name, it survives renames
- unlike the visible label, it is unique within a form

It is hidden from contributors and assigned server-side:

- `FieldKeyAssignmentListener` assigns it when the element is created
- `FormLogicSyncService` assigns it on the fly to legacy elements it touches (sync target,
  resolved rule sources, and every logic element visited during duplication cleanup)

## Stored rule format

Each `logics` entry is stored as JSON.

Example:

```json
{
  "logicId": "a1b2c3d4",
  "sourceNodeId": "4028c1e2-934f-2f92-0193-4f6ac4f00041",
  "sourceFieldKey": "550e8400-e29b-41d4-a716-446655440000",
  "sourceFieldName": "role",
  "sourceFieldType": "fmdb:select",
  "valueKind": "choice",
  "operator": "notIn",
  "values": ["marketing", "sales"]
}
```

An element is shown when **all** its rules are satisfied, or **one** of them when its `logicsMatch` is `any`
([How the rules of an element combine](#how-the-rules-of-an-element-combine)). The keys of a rule, and what
each side does when one is missing:

### The fields of a rule

| Key | Type | Written by | Present on | Meaning, and when it is absent |
|---|---|---|---|---|
| `logicId` | string, 8 characters | the editor at the rule's first edit; the save-time sync when empty | every rule | Identifies the rule: it is the name of the `logicsSrc/<logicId>` child node that holds the weak reference to the source. Absent → generated at save. |
| `sourceType` | string | the editor | provider rules; absent or `field` on a field rule | What the rule designates: absent or `field`, another field of the form; `jsVariable`, `urlParam` or `cookie`, a built-in provider ([Sources outside the form: providers](#sources-outside-the-form-providers)); `<module>:<name>`, a source another module registers ([Sources another module registers](#sources-another-module-registers)). A value no installed module provides is kept verbatim and fails closed. |
| `sourceFieldKey` | string, UUID | the editor when the source already has a `fieldKey`; backfilled by the sync from the resolved source | field rules | The **business reference** to the source field, its `fieldKey`: the primary resolution criterion, it survives rename, copy and import. Absent → the source is resolved from `sourceNodeId`, then `sourceFieldName`, and the key is written back. |
| `sourceNodeId` | string, JCR UUID | the editor; rewritten by the sync to the resolved node | field rules | The technical identifier of the source: fast path and tie-breaker. It changes on import and copy, which the sync repairs. |
| `sourceFieldName` | string | the editor | field rules, **required** | The system name of the source field: the last resolution fallback, and the name the server reads the submitted value by. A field rule without it is a targetless leftover — an **Add** never completed — skipped by both evaluators and removed at save. |
| `sourceFieldType` | string | the editor | field rules | The primary type of the source (`fmdb:select`…), editor metadata: a per-type descriptor exists where a built-in type deviates from its kind (the select's `options` property, the checkbox's operators). The evaluators do not read it. |
| `valueKind` | `choice`, `date`, `number`, `boolean`, `text` | the editor, from the value-kind mixin of the source | field rules | Picks the comparison semantics where an operator is shared across kinds: `between` compares numerically for `number` and as strings otherwise, and only `date` gives the `today` sentinel its meaning. Absent (a rule stored before it existed) → string comparison, `today` a literal. |
| `variable`, `param`, `cookie`, or the config key of a registered source | string | the editor | provider rules: exactly one, the provider's config key | What the provider reads: a dotted `window` path, a query-string parameter name, a cookie name, or what the registered source names. The server does not know the providers: it takes the single string key outside the shared ones as the reference, and none or several is unevaluable (fail-safe). Blank → leftover, removed at save: for a built-in, its own config key; for any other source, a rule whose one key outside the shared ones holds a blank string. |
| `operator` | string | the editor | every rule, **required** | The comparison, one of the table below. Absent → the rule is skipped by both evaluators; unknown → fails closed (`data-fmdb-logic-unresolved`, one console warning). |
| `value` | string | the editor | the single-valued operators | The expected value. `today` on a `date` kind means the submission day. |
| `values` | array of strings | the editor | the list operators, and `between` | The expected values of a list comparison, or the two bounds `[from, to]` of `between`. |

A field rule carries no `sourceType`, a provider rule none of the `source*` keys nor `valueKind`.
The save-time sync keeps every key it does not know; the editor rewrites a rule from the keys above
when the author edits that rule, keeping an unknown `sourceType` as it is.

### Which operators take `value`, `values` or nothing

| Operators | Kind of source | Carries |
|---|---|---|
| `in`, `notIn` | choice (select, radio) | `values`: the field's value is one of them / none of them |
| `containsAny`, `containsAll` | choice (checkbox group) | `values`: the checked choices include any / all of them |
| `isChecked`, `isUnchecked` | choice (single checkbox) | nothing |
| `before`, `after`, `on` | date | `value`: an ISO day, or `today` |
| `between` | date, number | `values`: `[from, to]`, both inclusive; either bound may be `today` on a date kind; an interval whose start is past its end matches nothing |
| `eq`, `neq`, `lt`, `lte`, `gt`, `gte` | number | `value`, compared as numbers: a side that is not a finite number never satisfies the rule |
| `isTrue`, `isFalse` | boolean | nothing: true is a checked box or any value but `false` |
| `isEmpty`, `isNotEmpty` | text | nothing; emptiness is whitespace-blankness |
| `equals`, `contains` | text, and the providers | `value`: case-sensitive; on a field, an empty expected value never matches (`isEmpty` covers that case) |
| `notEquals` | the providers only | `value` |
| `exists`, `notExists` | the providers only | nothing: whether the variable, parameter or cookie is defined |

The server evaluates field rules only: a provider rule is evaluated from the state the browser
declares with the submission (next sections). `ConditionalLogicRule` (Java) and
`conditionalLogic.ts` (browser) are the two readers of this format, `ConditionalLogic.utils.ts`
its writer.

### Date rules relative to the submission day

A date rule (`before`, `after`, `on`, `between` on a `date` value kind) may compare against
the **submission day** instead of a fixed date: the stored `value` — or either entry of
`values` for `between` — is then the sentinel string `today`, which the editor writes when
the contributor checks the **Submission day** toggle next to the date input. The sentinel
is unambiguous because a date input can never produce that literal, and it only applies to
date comparisons — a text rule comparing against the string `today` keeps comparing the
literal.

Each evaluator resolves the sentinel at evaluation time: the browser uses the visitor's
local calendar day on every re-evaluation, and the server uses the day the submission
declared (see the logic state header below). The stored rule always keeps the sentinel,
never a resolved date.

## How the rules of an element combine

The `logicsMatch` property of `fmdbmix:formLogicElement` sets how the rules of one element combine. The
editor shows it above the rules as **Show this element when**:

- `all`, **all rules match**: the element shows when every rule is satisfied. This is the default. An
  absent or unknown value reads as `all`, so a form saved before the property existed keeps its behavior.
- `any`, **at least one rule matches**: the element shows when one rule is satisfied.

The choice has no effect on an element with one rule or none. There are no groups of rules and no
nesting. A request such as "(a and b) or c" often reduces to one OR. Example: a step shows for "an amount
of 3 million or more, or an amount under 3 million and a change expected". When the amount is a required
field, this condition is the same as "an amount of 3 million or more, or a change expected". The step then
takes two rules in `any` mode.

A container still applies AND across levels: a hidden step or fieldset hides every element inside it,
whatever the mode of that element.

The render writes `data-fmdb-logics-match="any"` next to `data-fmdb-logics`, and only for `any`, so the
browser reads `all` when the attribute is absent. `FormFieldMetadataCollector` reads the property for the
server, and `ConditionalLogicEvaluator` keeps four results per rule: satisfied, failed by measurement,
failed by the fail-safe, and ignored, for a `between` interval that the submission day emptied
([Server-side consequence](#server-side-consequence) defines the fail-safe and the ignored rule).
The evaluator combines the results as follows:

| Rule results | `all` | `any` |
| -- | -- | -- |
| one rule is satisfied | the other rules decide | visible |
| measured failures only | hidden, measured | hidden, measured |
| measured and fail-safe failures, no rule satisfied | hidden, measured | hidden, fail-safe |
| satisfied rules and fail-safe failures only | hidden, fail-safe | visible |
| ignored rules only | visible | visible |

A measured verdict lets the server reject a value sent for the hidden element (`FMDB-013`). A fail-safe
verdict only skips the required validation. In `any` mode, a rule that cannot be evaluated makes a
"no match" verdict a fail-safe, because that rule could have matched.

## Sources outside the form: providers

A rule may designate something other than a previous field. `sourceType` names the provider,
and the rule carries that provider's single config key instead of any source-field key:

| `sourceType` | Config key | Designates |
|---|---|---|
| absent, or `field` | — (uses `sourceFieldKey` & co.) | another field of the same form |
| `jsVariable` | `variable` | a dotted `window.*` path; segments may be numeric array indexes, e.g. `dataLayer.0.event` |
| `urlParam` | `param` | a query-string parameter of the page URL |
| `cookie` | `cookie` | a cookie readable from JavaScript |

```json
{
  "logicId": "e5f6a7b8",
  "sourceType": "urlParam",
  "param": "utm_campaign",
  "operator": "equals",
  "value": "spring-sale"
}
```

Every provider state is a single optional string, so all of them offer the same operators:
`exists`, `notExists`, `equals`, `notEquals`, `contains`.

A rule that cannot be evaluated — a `sourceType` no module provides on this page, a
missing reference, an unknown operator — fails closed everywhere: the rule fails, so the
target field stays hidden unless another rule matches in `any` mode, its wrapper carries
`data-fmdb-logic-unresolved` naming the reason, and a console
warning is emitted once per reason. An unevaluable rule therefore never silently behaves
like an evaluated one.

### Sources another module registers

The table lists the built-in providers. Another module adds a source of its own, and the core
modules never name it ([ADR 0001](../adr/0001-extension-modules-register-logic-sources.md)). The
source's id is `<module>:<name>`, such as `jexperience:profile`: it is stored in every rule, so the
module part keeps two modules from colliding and names the module a rule needs. Its config key is any
key that is neither a shared rule key nor the key of a built-in.

A source has two halves, registered apart because they run apart:

- **The editor half** is an entry of the `@jahia/ui-extender` registry, type
  `formidableLogicSource`, key the source's id, that the module's jContent bundle adds at
  `jahiaApp-init`. The rule row merges it with the built-ins when it renders
  (`formidable-engine/src/javascript/ConditionalLogic/README.md`).
- **The page half** is pushed onto `window.formidableLogicSources` by the module's page script. The
  form's script takes the array over when it first evaluates: what was pushed before it ran is
  registered then, and a later push registers at once and dispatches `fmdb:logic-invalidate`, so the
  order of the two scripts does not matter. A throw of the source's code counts as unavailable.

Both halves follow `EditorLogicSource` and `PageLogicSource` of
`@jahia/formidable-library/logic-sources`. An entry outside the contract is ignored with a warning,
and the first registration of an id wins.

The page parses a rule without its source: it keeps every string key that is no shared rule key, so a
rule parsed before the module's page script ran keeps its reference. Once the source registers, the
rule is evaluated again on the key the source declares: a rule stored under another key fails closed
as a missing reference.

A rule whose source no module registered — the module never deployed, or uninstalled with rules still
stored — fails closed in the three places:

- the page fails the rule and flags its wrapper `source:<id>`, so the field stays hidden unless another
  rule matches in `any` mode;
- the page declares nothing for the source at submit time, so the server fails the rule too;
- the editor shows the rule with the unknown-source message, and never writes it back from the row.

### Server-side consequence

Provider state lives in the browser, and the submitted field values do not carry it. At
submit time the browser therefore **declares** the provider state it saw — the current
value (or absence) of every reference the form's rules read — in the
`X-Formidable-Logic-State` header (base64-encoded JSON, the same transport pattern as the
captcha token). The server evaluates provider rules against that single declaration, so
every rule reading the same reference gets the same answer.

The decoded payload is versioned JSON: `v` names the schema version (currently `1`), and
`providers` maps each provider source type to the references it read — the declared value
as a string, or `null` for "read and absent" (distinct from an empty string). Only the
references actually used by the form's rules are declared, never the whole browser state.
When a rule compares a date against the submission day, the visitor's local calendar day
rides along as `today`:

```json
{
  "v": 1,
  "providers": {
    "cookie":   {"consent-marketing": "yes"},
    "urlParam": {"promo": null}
  },
  "today": "2026-08-20"
}
```

The declared day is only accepted when it is a day it currently **is somewhere on
Earth** — the window from the westmost inhabited offset to the eastmost (UTC-12 to
UTC+14, the same widening the date bounds use), derived from the evaluation instant
rather than from the server's own calendar day; both evaluators then resolve `today`
to that same agreed day, and date-vs-today verdicts stay exact measurements. A day
outside the window is ignored like a missing declaration: the server then knows the
visitor's day only up to that window, so it evaluates each date-vs-today rule against
every day the window allows (two or three), and a verdict that flips inside the window
degrades to the fail-safe (hidden, required skipped, nothing acted upon) instead of
ever rejecting a value the visitor's own picker legitimately allowed.

A `between` rule mixing the submission day with a fixed date can be **emptied by time
alone**: `[today → fixed]` once the fixed date is over, `[fixed → today]` until it is
reached. Such an interval matches nothing by construction, so both evaluators **ignore
the rule**: it takes no part in the verdict, and an element whose rules are all ignored
shows, as an element without rules does. Counted as satisfied, it would show an element
in `any` mode forever, and counted as failed, it would hide it forever. Near the flip,
the ambiguity window makes the verdict a fail-safe like any day-dependent one, with one
exception: in `all` mode, an emptied day agrees with a day that satisfies the rule, because
neither blocks the element. The rule
editor steers away from authoring these (each calendar is bounded by the other side,
equality included since both bounds are) and warns when a stored rule currently matches
no date.

Deployment note: the sentinel travels in the ordinary rule value, so a runtime that
predates it compares the string `today` literally (a `before` rule would then always
hold). Both modules ship in the same release — upgrade them together before authoring
submission-day rules, and do not author such rules while an older formidable-elements
still serves the forms.

A declaration the server cannot interpret — unreadable base64, malformed JSON, a version
other than `1` — is treated as no declaration at all (the fail-safe below), never as an
error: a generation mismatch between a deployed client and server must degrade to the safe
behaviour, not to a wrong reading.

With a declaration, a provider-gated field behaves like a field-gated one: visible fields
have their **required validation enforced**, and a value submitted for a field the
declaration hides is **rejected** (`FMDB-013`, see below). Without a declaration — an older
client, a direct HTTP call — the historical fail-safe applies: the rule counts as not
satisfied, and the field as hidden unless another rule matches in `any` mode. A hidden
field's required validation is skipped and its submitted values are kept. In practice: *a required field shown only by a provider rule is enforced for browsers
that declare, and optional for clients that do not.* Use a field source when required-ness
must hold against any client.

### Coherence check: values for provably hidden fields are rejected

A field hidden in the browser has its controls disabled, and disabled controls are not
submitted. So when the server can **prove** a field was hidden — from submitted values for
field-sourced rules, or from the submission's own declaration for provider rules — a value
for that field cannot come from an honest browser. Such a submission is rejected with
`FMDB-013` instead of storing the value.

This is a coherence check, not enforcement: the declaration is forgeable, and a client that
declares nothing simply keeps the fail-safe above. What it guarantees is that one single
declared state backs every rule reading it (complementary conditions can no longer both
fail), and that a value smuggled into a provably hidden field is detected instead of
reaching the stored submission, the results screen, exports and form actions.

### A field that becomes hidden loses what was typed in it

Hiding a field disables every control inside it, and a disabled control is not submitted. So if
a condition turns false *after* the visitor filled the field, the value they typed is dropped
silently — it is not stored, and no error is shown.

This is intended for field sources: a field the visitor can no longer see must not contribute a
value. It is worth knowing for providers, because their state moves without any visitor action —
a consent cookie revoked in another tab, a datalayer entry replaced by a client-side route
change — so the case is reachable without anyone doing anything wrong. Prefer conditions on
state that is stable for the lifetime of the page, and avoid gating an already-filled field on
something that can flip late.

### Asking for a re-evaluation

A JS variable is sampled, because a plain object gives no change notification. Anything that
changes provider state can instead ask for an immediate re-evaluation by dispatching a
`fmdb:logic-invalidate` event — after pushing to a datalayer, after a consent banner is
answered, after a client-side route change. It is listened for on the document, so
dispatching it there reaches every form on the page:

```js
document.dispatchEvent(new Event("fmdb:logic-invalidate", {bubbles: true}));
```

Dispatching it on an element inside the page works too, but only with `bubbles: true` —
the event has to bubble up to the document.

Note that only **leaf** values are watched reliably: a variable pointing at an object
stringifies identically whatever changes inside it, so mutating the object without replacing
the watched value produces no re-evaluation. Dispatch the event in that case.

## Repository-side structure

For each target field carrying `fmdbmix:formLogicElement`, the repository may also contain:

```text
TARGET element (the fieldset that shows/hides)
  ├─ fieldKey = "..."
  ├─ logics = ["{ \"logicId\": \"a1b2c3d4\", \"sourceFieldKey\": \"550e...\", ... }"]
  └─ logicsSrc (fmdb:logicList)                          (technical storage)
       └─ a1b2c3d4 (fmdb:logicSrc)                       ← node name = logicId
            └─ logicNodeSource ────weakreference────▶ SOURCE element (the select)
                                                        └─ fieldKey = "550e..."
```

Intent:

- `logics` remains the authoring format
- `logicsSrc` is technical storage
- `logicNodeSource` is the repository-native weakreference used by server-side metadata collection and runtime enrichment

Mind the two distinct identities in that picture:

- **`logicId` identifies the rule.** Its only job is pairing the JSON entry of the
  `logics` array with its storage twin `logicsSrc/<logicId>` — a link internal to the
  target element, whose two sides travel together in any export or copy. It is never
  what breaks.
- **`fieldKey` identifies the source field.** It is the pointer that survives what
  kills the other source references: an import regenerates every JCR UUID (so
  `sourceNodeId` and the `logicNodeSource` weakreference both die), a rename changes
  the node name behind `sourceFieldName`, and homonym fields make a name ambiguous.
  `logicId` cannot help there — it only leads back to the rule's own storage node,
  whose weakreference is just as dead.

In short: `logicId` answers "which rule is this?", `sourceFieldKey` answers "which
field does this rule listen to?".

## Resolution order (at save time)

This resolution belongs to `FormLogicSourceResolver` and runs when a form is SAVED (the
sync listeners): it is what keeps the stored JSON pointing at the right field across
renames and duplications. Neither runtime evaluator re-runs it — the browser matches on
`sourceNodeId`/`sourceFieldName` against the rendered wrappers, and the server resolves
through the collected `logicId` map; both rely on this save-time sync having backfilled
the JSON. The order used at save time:

1. when the rule carries a `sourceFieldKey`:
   1. `sourceNodeId`, if the designated node carries that key (tie-breaker while several
      nodes transiently share a key, e.g. right after a same-form duplication)
   2. the existing `logicsSrc/<logicId>/logicNodeSource` weakreference, under the same
      key-match condition
   3. the first field (document order, before the target) whose `fieldKey` matches
2. legacy chain, for rules stored before `fieldKey` existed:
   1. `sourceNodeId` from the JSON rule
   2. an existing `logicsSrc/<logicId>/logicNodeSource` weakreference, if still valid
   3. `sourceFieldName` as fallback

Whatever path resolved the source, the sync then backfills the JSON: `sourceNodeId` is
refreshed and `sourceFieldKey` is written from the resolved source's `fieldKey` (assigning
one to the source when missing). Legacy rules therefore converge to the new format on
their first sync.

## Synchronization rules

`FormLogicSyncService` is responsible for keeping JSON and `logicsSrc` aligned.

### During normal authoring

When `logics` is added, changed, or removed:

1. ensure the target element has a `fieldKey`
2. drop targetless leftover rules (see below)
3. parse each JSON rule
4. ensure every rule has a `logicId`
5. resolve the source field (see resolution order)
6. update `sourceNodeId` and `sourceFieldKey` in the JSON if needed
7. create or update `logicsSrc/<logicId>`
8. remove orphan `logicsSrc` children not referenced by any remaining JSON rule

### Targetless leftovers are removed at save

A rule whose target was never chosen can do nothing but hide its field in live
(rules fail closed), so the save-time synchronization removes it instead of
storing it: a field rule without a source field, or a rule of one of the
providers **this module version ships** whose reference is empty (`variable`,
`param`, `cookie`). These are the leftovers of an "Add" click that was never
configured.

The cleanup is deliberately narrow, everything else round-trips untouched:

- a reference that is **filled but invalid** is kept — it carries intent, the
  editor shows it in error and the runtime fails closed;
- a rule of any **other source type** — a source another module registers, or
  one authored by a newer module version — is removed only when its
  configuration is one string key, the shape every source stores, and that
  string is blank; any other shape is never touched, as the core cannot tell
  it empty;
- an unparseable entry is kept as stored rather than silently lost.

### After duplication, import, or session-save copy

When a subtree duplication occurs:

1. when the added node is an element inside an existing form (same-form copy/paste),
   remap `fieldKey` collisions first: every copied element whose key already exists
   outside the copied subtree gets a fresh key, and rules **inside the copied subtree**
   are rewritten to the fresh keys — the copy references its own internal sources,
   the original is untouched
2. assign a `fieldKey` to every logic element that lacks one
3. find `logicsSrc` entries whose weakreference points outside the current form
4. remove only those broken or out-of-scope `logicsSrc` children
5. preserve the JSON `logics` entries
6. rerun synchronization so the source can be rebound from `sourceFieldKey`,
   `sourceNodeId`, a still-valid local weakref, or `sourceFieldName`

Full-form duplications and cross-form copies never collide (keys are random UUIDs), so
step 1 is a no-op for them; import repair relies on `sourceFieldKey` (JCR UUIDs change,
exported properties do not).

## Invariants

The system should maintain these invariants:

1. every valid JSON rule has a non-empty `logicId`
2. every field rule converges to carrying a `sourceFieldKey` after its first sync
3. `fieldKey` is unique within a form once duplication remapping has run
4. every live `logicsSrc/<logicId>` child corresponds to an active JSON rule
5. `logicNodeSource` must point to a source field within the same form when the mapping is valid

## Import/export and copy behavior

### Import/export

The model relies on:

- `sourceFieldKey` in JSON (survives the UUID changes caused by import)
- `sourceNodeId` in JSON (fast path, repaired when stale)
- `logicNodeSource` weakreferences in `logicsSrc`

Import/export no longer involves any legacy field-id migration path. Any repair work is about rebinding broken or out-of-scope references, not migrating an older persisted identifier format.

### Copy/paste or workspace copy

- a rule is valid only if its source can still be resolved safely in the copied form
- broken external weakrefs are removed
- surviving JSON rules are rebound when possible
- unresolved rules may remain degraded until a valid source can be resolved again

The duplication cleanup listener currently runs for:

- `IMPORT`
- `WORKSPACE_COPY`
- `SESSION_SAVE` copy paths such as GraphQL `copyNode`

The `SESSION_SAVE` support exists because some supported copy flows do not surface as `WORKSPACE_COPY`. The listener is guarded and only runs when the added node or copied form subtree already contains `logics`, `logicsSrc`, or a `fieldKey` (freshly created elements have none of those, so normal authoring is unaffected).

## Historical limitation: duplicate system names

Before `fieldKey`, conditional logic was not fully safe when two different fields shared
the same system name (e.g. `termination/select-an-option` and `reduction/select-an-option`):
when `sourceNodeId` and the weakref were both unavailable, the name-based fallback could
bind the rule to the wrong homonym.

Rules carrying a `sourceFieldKey` are immune: the key designates one specific field
regardless of names and labels. The limitation only remains for legacy rules that have
never been re-synced (their first sync backfills the key from whatever source the legacy
chain resolves — keeping system names unique until then remains a good practice).
