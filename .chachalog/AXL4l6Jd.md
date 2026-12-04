---
# Allowed version bumps: patch, minor, major
formidable: patch
---

The detail of a held submission in the quarantine manager screen now lists every check of the form for each file, in the order of the list. A check with no outcome says why: it does not apply to the file, an earlier check did not pass the file, the submission was decided before its turn, the run has not called it yet, or no service handles its type. Before, a check that did not run was missing from the detail, so it looked as if the form did not have it. The GraphQL type `FmdbqCheckOutcome` gets a `status` field, and its `verdict` and `sha256` are null for a check with no outcome.
