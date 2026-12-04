---
# Allowed version bumps: patch, minor, major
formidable: minor
---

The detail of a held submission in the quarantine manager screen now lists every check of the form for each file, in the order of the list. A check with no outcome says why, such as "does not apply to this file" or "not run: an earlier check has not passed this file". When the form was deleted, or its list cannot be read, the detail says so. The GraphQL type `FmdbqCheckOutcome` gets a `status` field, and its `verdict` and `sha256` are now null for a check with no outcome: a client that reads them as never null must handle null. `FmdbqFile` gets `checksListed`.
