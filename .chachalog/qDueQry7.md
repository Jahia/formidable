---
# Allowed version bumps: patch, minor, major
formidable: patch
---

The scheduled quarantine run now comes back to a submission that waits for its next attempt. Before, the query that finds the due submissions of a site never matched a submission in state `checking` with a next attempt: a check that answered with a ticket was never polled, and a retryable failure was never tried again, so the submission stayed at one attempt. Only "Run now" reached it.
