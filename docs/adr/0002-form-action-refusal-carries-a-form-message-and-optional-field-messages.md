---
status: proposed
date: 2026-12-15
decision-makers: the Formidable maintainers
---

# A form action's refusal carries a form-level message and optional field messages

## Context and Problem Statement

A form action that refuses a submission (a failed sign-in, a rate limit, a record a CRM rejects) knows why, and the visitor reads only the form's generic error message and an opaque error code. Field actions already tell the visitor why they refuse a value, through messages anchored under the field. An accepted submission already carries a message of the action above the form.

How does a form action's refusal reach the visitor?

## Decision Drivers

* The visitor reads why the submission was refused, in the submission's locale.
* An action that checks a secret, such as a sign-in, gives no hint of which value was wrong.
* A refusal that a retry may cure, such as a rate limit, does not block the form until a value changes.
* The browser reads one shape for the message of an action, on an accepted and on a refused submission.
* Extension modules that throw the engine's exception today keep compiling.

## Considered Options

* A form-level message, mandatory, with optional messages anchored on fields
* A form-level message only, because an action that rejects one value, such as a VAT number, cannot point the visitor at the field to correct
* Messages anchored on fields only, in the shape field actions use, because most refusals concern no field, and an anchored error blocks the form until the visitor changes a value that may be correct

## Decision Outcome

Chosen option: "A form-level message, mandatory, with optional messages anchored on fields", because it is the only option that serves both a refusal about the whole submission and a refusal of one value, and it lets the action decide to name no field. The form-level message uses the key of the accepted submission's message, and the field messages use the shape of a field action's refusal, so the browser reads a key it already knows and reuses the reader of field messages.

### Consequences

* Good, because every refusal explains itself above the form, and a sign-in names no field.
* Good, because the browser anchors an action's field messages with the code of the field actions.
* Bad, because the refusal API and its response keys are a public contract of the engine, under its semantic versioning.
* Bad, because an action author chooses the level of each field message, and an error on a value that a retry would accept blocks the form.

### Confirmation

Unit tests of the pipeline and the servlet check the error code, the escaped form-level message and the anchored messages, and DOM tests of the island check the banner and the anchors. Review confirms that the response carries no message for a field that the submitted form does not declare or that conditional logic hides.
