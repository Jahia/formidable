---
# Allowed version bumps: patch, minor, major
formidable: patch
---

The quarantine run now waits at most `checkTimeoutSeconds` (2 minutes by default) for each call of a check. A slow or blocked call counts as a retryable failure, `check.timeout`, and the run goes on; a check set to reject the file when its service is unavailable rejects it. Before, a call that never returned held the run of the site on that server, and no later run of the site could start. The documentation of the check API states the rules for a check: time-outs, rate limits and tickets.
