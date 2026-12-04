---
# Allowed version bumps: patch, minor, major
formidable: minor
---

The detail of a held submission in the quarantine manager screen now lists every check of the form for each file, in the order of the list. A check with no outcome says why: it does not apply to the file, an earlier check has not passed the file, the submission was decided before its turn, the run has not called it yet, no service handles its type, or its status cannot be told, which the server log explains. Before, a check that did not run was missing from the detail, so it looked as if the form did not have it. When the form was deleted, or its list cannot be read, the detail says so. The GraphQL type `FmdbqCheckOutcome` gets a `status` field, and its `verdict` and `sha256` are now null for a check with no outcome: a client that reads them as never null must handle null. `FmdbqFile` gets `checksListed`.
