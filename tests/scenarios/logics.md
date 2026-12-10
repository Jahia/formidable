# Conditional Logic – Active Coverage

This document describes the conditional logic scenarios covered by the automated test suite.

## Covered by Cypress specs

| Spec | Coverage area | Description |
|------|--------------|-------------|
| `50-conditional-logic-selector-type.cy.ts` | Content Editor selectorType UI | Source filtering, operator switching, date inputs, exclusion of used sources, reload |
| `51-conditional-logic-copy-paste.cy.ts` | Form duplication (GraphQL `copyNode`) | Weakref rebinding, duplicate source names, single-field degradation |
| `52-conditional-logic-backend.cy.ts` | Backend synchronization | logicsSrc creation/update/removal, rename resilience, logicId/sourceNodeId persistence |
| `53-conditional-logic-import.cy.ts` | Import (GraphQL `importContent`) | Weakref rebinding to imported nodes, duplicate source names |
| `510-conditional-logic-today.cy.ts` | Submission-day date rules | Today toggle storage round-trip, live visibility following the visitor's day, declared day at submit |
| `516-conditional-logic-any-match.cy.ts` | Rule mode (`logicsMatch`) | The edit dialog offers the mode above the rules, `all` by default; in `any` mode a step shows on one matching rule, and the server accepts its values then and rejects them (FMDB-013) when no rule matches; an element without a mode keeps AND |
| `security/42-logic-coherence.cy.ts` | Server-side coherence | FMDB-013 for provably hidden fields, declared-day plausibility clamp, one-day ambiguity fail-safe |

## Covered by Java unit tests

Location: `formidable-engine/src/test/java/org/jahia/modules/formidable/engine/logic/`

- `ConditionalLogicRule.parse` — rule parsing and normalization
- `ConditionalLogicEvaluator` — all operators (in/notIn, isChecked/isUnchecked, containsAny/containsAll, before/after/on/between), transitive visibility, AND logic, OR logic when `logicsMatch` is `any`, the today sentinel (declared-day resolution, plausibility clamp, ambiguity-window fail-safe)
- `FormLogicSyncService` — logicId normalization, sourceNodeId normalization, weakref preservation, duplicate-parent visibility, degraded fallback to sourceFieldName

## Test fixture (Cypress)

Fields created for conditional logic tests:
1. `role` — `fmdb:select` with choices: `admin`, `editor`, `viewer`
2. `accept-terms` — `fmdb:checkbox` (single) with choice: `accepted` / `I accept`
3. `start-date` — `fmdb:inputDate`
4. `notes` — `fmdb:textarea`
5. `nickname` — `fmdb:inputText`

## Coverage boundary

- The real jContent clipboard UI flow (copy/paste from the UI toolbar) is **not** covered — only GraphQL `copyNode`.
- Frontend runtime visibility (show/hide in preview/live) is **not** covered by Cypress yet.
- Server-side submission with conditional logic (hidden fields skip validation) is **not** covered by Cypress yet — only by Java unit tests via `ConditionalLogicEvaluator`.

## CI pickup

- Java tests: `mvn clean install`
- Cypress specs: picked up automatically by the integration test job

