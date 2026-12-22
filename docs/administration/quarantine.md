# The quarantine of the uploads

This page is for the administrator who installs and runs the optional module `formidable-quarantine`. The module
keeps the files that visitors upload to a form until checks qualify them. The design of the module is in
[Quarantine of the uploads](../architecture/quarantine.md).

## What the module does

The module takes the files of a submission out of the request, runs checks on them later, and then releases or
rejects the submission. A submission that the module keeps is a **held submission**.

A submission is held when all of these conditions are true:

- The form has the switch **Hold uploads in quarantine** on.
- The submission carries at least one file. The file of a sensitive field does not count.
- The site of the form has the module.

The form then has three lists, and each list receives different data:

| List | When it runs | What it receives |
|---|---|---|
| The actions on submission | In the request. | The values, and never a file. |
| **Quarantine checks** | After the request, in a scheduled run. | One file at a time. |
| **Actions after release** | When the module releases the submission. | The values and the released files. |

A submission with no file is not held. Its actions after release run in the request, after the actions on
submission.

When every check passes every file, the module releases the submission. When a check fails a file, the module
rejects the submission, or releases the values alone if the form asks for it. When no check can decide, the
submission waits for a manager in the state **Needs review**.

## Install the module on a site

The module needs `formidable-engine` and `graphql-dxm-provider` on the platform.

1. Install the module `formidable-quarantine` on the platform.
2. Enable the module on each site whose forms take files, as you enable any module on a site.
3. On each form that takes a file, turn on **Hold uploads in quarantine**.
4. Add at least one check to the **Quarantine checks** list of the form.
5. Add the actions that need the files to the **Actions after release** list of the form.
6. Publish the form.
7. Grant the [manager role](#the-manager-role) to the people who review the held submissions. Each of them receives
   the [review digest](#the-review-digest).

A form with the switch on refuses a submission with a file when the module cannot keep it. The visitor gets the
error [FMDB-018](error-codes.md) in these cases, and no action of the form ran:

- The module is not installed on the platform.
- The module is installed, but the site of the form does not have it.
- The site lists a module that the platform does not know, such as an undeployed check module. No known module of
  the site brings `formidable-quarantine`.

To make the quarantine mandatory for every form of the platform, see
[A mandatory quarantine](configuration.md#a-mandatory-quarantine).

## Configure the checks of a form

The **Quarantine checks** list of a form names the checks that each file must pass. The scheduled run asks each
check that applies to a file, and the result of the list decides the submission:

- Every check that applies passes every file: the module releases the submission.
- A check answers **Fail** for a file: the module rejects the submission, or applies the
  [quarantine policy](#the-quarantine-policy-of-a-form) of the form.
- No check applies to a file: the submission goes to review with the reason `FILE_WITHHELD`.
- The list is empty: every held submission of the form goes to review with the reason `NO_CHECK`.
- The list names a check type that no deployed module serves: the submission goes to review with the reason
  `QUALIFIER_MISSING`. The run never skips a check.
- An in-process check would read a file before a remote check passed it: the submission goes to review with the
  reason `IN_PROCESS_FIRST`. This is true when the in-process check comes before a remote check, and also when no
  remote check applies to the file. The setting `allowInProcessFirst=true` lifts this refusal.

[The reasons of a review](#the-reasons-of-a-review) lists every reason that sends a submission to review.

A submission stays held when a check module is redeployed. A manager retries it when the check is available again.

### The allow-list check

The module ships one check, **Allowed file types** (`fmdbq:allowListCheck`). This check reads the name and the type
of a file, and never its content. It has two settings, and both are mandatory:

| Setting | Value |
|---|---|
| **Allowed extensions** | One extension per value, such as `pdf` or `png`. Case does not matter. |
| **Allowed MIME types** | One MIME type per value, such as `application/pdf`. Case and parameters such as `charset` do not matter. |

The check answers **Pass** when the extension of the file name and the detected MIME type of the file are both on
the lists. It answers **Fail** otherwise, with the reason `allowList.extensionRefused` or
`allowList.mimeTypeRefused`. A list with no entry is a mistake of the setup: the check answers
`allowList.notConfigured`, and the submission goes to review with its data.

A **Pass** of this check means only that the type of the file is allowed. If the allow-list check is the only check
of the list, the module releases every file of an allowed type with no scan. Put a scanner after the allow-list
check in the list.

### A check from another module

A scanner or any other check comes from a check module that a developer writes. The check module implements the
check API that `formidable-quarantine` exports, in the package `org.jahia.modules.formidable.quarantine.api`. The
design of the API is in [The check API](../architecture/quarantine.md#the-check-api). A check type can declare two
common settings:

- `onInconclusive`: `review`, the default, sends the submission to review when the check cannot decide. `reject`
  rejects it.
- `onUnavailable`: `retry`, the default, tries the check again until `maxAttempts`. `reject` rejects the submission.

An in-process check reads the bytes inside the server, and a remote check sends the bytes to another service. By
default, the run refuses an in-process check that would read a file before a remote check passed it. The run reads
only the checks that apply to the file, and a check that reads the metadata alone does not count. So the run refuses
two cases:

- An in-process check comes before the first remote check that applies to the file.
- An in-process check applies to the file, and no remote check applies to it.

The submission then goes to review with the reason `IN_PROCESS_FIRST`. The setting `allowInProcessFirst=true` lifts
this refusal.

#### Rules for the developer of a check

The run calls one check at a time for a site, and holds the lock of the site meanwhile. So a check follows these
rules:

- **Time limit.** The run waits for each call, a submit or a poll, up to `checkTimeoutSeconds` (2 minutes by
  default). A call that takes longer counts as a retryable failure with the reason `check.timeout`. The run tries
  the file again after the back-off, except for a check whose `onUnavailable` is `reject`: it rejects the file at
  once, as on any other failure. Set the connect and read time-outs of the HTTP client of the check below that
  limit. The check then answers a failure itself, and leaves no thread behind. The run has a few threads for the
  calls of every site, and a call left behind keeps its thread: while all of them wait, the run of each site stops
  before its next call, and counts no attempt.
- **Rate limit.** When the service refuses for a rate limit, such as HTTP 429, or is down, answer a retryable
  failure at once. Do not wait or retry inside the call: the back-off of the run spaces the attempts, and
  `maxAttempts` bounds them.
- **Ticket.** When the service takes time to judge a file, answer a ticket once the upload is done, and read the
  verdict in `poll`. Never wait for the verdict inside `submit`. The run keeps the ticket between its passes, and a
  poll that times out keeps it too. A submit that times out has no ticket, so the next attempt uploads the file
  again.
- **No remote call in `appliesTo`.** The decision reads the metadata of the file only, and has no time limit.

## The quarantine policy of a form

The section of the switch **Hold uploads in quarantine** offers a second switch, **Quarantine policy**. The policy
applies only while the quarantine switch is on. It takes effect when the form is published. A form without the
policy rejects a submission whose file a check failed, and shows no value to a manager.

| Setting | What it does |
|---|---|
| **When a check fails a file** | **Reject the submission** is the default. **Delete the files and release the values** deletes the bytes of every file, then runs the actions after release with the values alone. |
| **Name of the scan status** | This setting names a value that the module adds to the values of the actions after release, such as `documentScanStatus`. Empty adds no value. When it is set, the two texts below are required. |
| **Scan status when the files are released** | The scan status takes this value when every check passed the files, or when a manager released them. Required when a name is set. |
| **Scan status when the values are released alone** | The scan status takes this value when the values go out with no file. Required when a name is set. |
| **Show the values to the managers** | The manager screen shows the public values of a held submission. Sensitive values never appear. |
| **File access of the reviewers** | This setting lowers the [file access](#the-file-access) for this form. Empty keeps the file access of the site. |

**Delete the files and release the values** also applies when a manager rejects a submission in review. It applies
only if no action after release ran yet. Another reason to reject, such as `onInconclusive=reject`, still rejects.

The name of the scan status is a letter, then up to 63 letters, digits, `_` or `-`. No field of the form may have
that name. If a field has it, the module logs an error, sends a passed submission to review with the reason
`SCAN_STATUS_TAKEN`, and rejects a failed one.

An action after release drops an empty value: Save to JCR stores no property for it. So an empty text would add no
scan status at all. The editor refuses to save a policy that sets a name and leaves a text empty. A form published
before this check can still have an empty text. Its releases then write `clean` or `failed`, and the module logs a
warning that names the form. The editor refuses every save of such a form, a change of its title included, until both
texts are set; a change of one of its fields still saves. To choose the text, edit the policy of the form and publish
it.

## The scheduled run and the purge

Two jobs run on the processing server only: the run of the checks and the purge of the finished submissions. The
module schedules both jobs each time it starts.

### The configuration files

The module reads four OSGi configurations. Jahia copies each file to `digital-factory-data/karaf/etc/` the first
time the module starts, and then never overwrites your copy. Edit the file, or use the provisioning API
(`editConfiguration` with the PID). A change applies with no restart. A setting that the file does not contain takes
its default.

| PID and file (`karaf/etc/<PID>.cfg`) | Setting | Default | What it sets |
|---|---|---|---|
| `org.jahia.modules.formidable.quarantine.run` | `periodSeconds` | `60` | The period of the scheduled run, in seconds. `0` turns the scheduled run off, and then no check runs. |
| | `backoffInitialSeconds` | `60` | The delay before the second attempt, in seconds. |
| | `backoffFactor` | `2` | The factor that multiplies the delay at each attempt. It is at least `1`. |
| | `backoffCapSeconds` | `3600` | The longest delay between two attempts, in seconds. |
| | `maxAttempts` | `10` | The number of attempts after which the submission goes to review with the reason `ATTEMPTS_EXHAUSTED`. |
| | `lockLeaseSeconds` | `600` | How long the lock of the run of a site stays taken after a server stopped without a release. |
| | `checkTimeoutSeconds` | `120` | How long the run waits for one call of a check. A longer call is a retryable failure, `check.timeout`. At most half of `lockLeaseSeconds`. |
| | `maxSubmissionsPerPass` | `500` | The largest number of due submissions that one pass over a site takes: first the submissions that were never tried, oldest first, then those whose next attempt comes first. The next pass, one period later, takes the rest. |
| | `allowInProcessFirst` | `false` | `true` lets an in-process check read a file that no remote check passed first. The check can then come before a remote check, or apply to a file with no remote check. |
| `org.jahia.modules.formidable.quarantine.retention` | `retentionDays` | `30` | The number of days that the module keeps a completed or rejected submission after its last change. |
| | `periodSeconds` | `86400` | The period of the scheduled purge, in seconds. `0` turns the scheduled purge off. |
| `org.jahia.modules.formidable.quarantine.digest` | `serverUrl` | empty | The scheme, the host and the port of the link in the [review digest](#the-review-digest). |
| | `maxEntries` | `50` | The largest number of submissions that one digest lists. |
| `org.jahia.modules.formidable.quarantine.files` | `fileAccess` | `none` | The ceiling of the [file access](#the-file-access), `none` or `download`. |

A value that the module cannot use is logged with a warning, and the default applies. Examples are a negative
`retentionDays`, a `lockLeaseSeconds` that is not positive, a `checkTimeoutSeconds` that is not positive, a
`maxSubmissionsPerPass` that is not positive, and a back-off that is not valid. A `checkTimeoutSeconds` above half of `lockLeaseSeconds` is lowered to that half, with
a warning.

The purge deletes only a submission in the state **Completed** or **Rejected** whose last change is older than the
limit. It deletes the record and the audit of the submission. A submission in any other state is never purged. The
first purge comes one period after the module starts, and at most one hour after.

A server administrator can also purge one site at once with the mutation `purge` of the GraphQL API. The mutation
uses the limit of the site, or the argument `olderThanDays` for that call.

The quarantine tree keeps no version history. A tree written by an earlier build of the module, before 1.0.0, gave
each of its nodes a version history. The purge deletes the nodes, but Jackrabbit keeps their histories in the
version storage. Only the orphan purge of the version storage of Jahia removes them: see
[Upgrade notes](upgrade-notes.md#an-earlier-build-of-the-quarantine-module-left-version-histories).

### The site settings

A site that has the module shows the section **Quarantine of the uploads** in its site settings. A value applies
once the site settings are saved, with no publication.

| Setting | What it does |
|---|---|
| **Retention of the finished submissions (days)** | This setting lowers `retentionDays` for the site. A value above the platform value is ignored, and so is a negative value. |
| **File access of the reviewers** | This setting lowers the [file access](#the-file-access) of the platform for the site. Empty keeps the platform value. |

## The manager role

The module creates the site role `formidable-quarantine-manager`, with the title **Quarantine manager**, when the role
is missing. The role grants these permissions on a site:

- `formidableQuarantineManage`: the list and the detail of the held submissions, and the operations Retry, Release,
  Resume and Reject.
- `jContentAccess` and `additionalAccordionAccess`: the entry of jContent and its accordion **Additional**, which
  lists the manager screen.
- Privileged access: the jContent interface admits only a privileged user.

> **Warning:** the privileged access lets a holder of the role read the drafts of the site, as an editor does. The
> role gives no write and no publication. Grant it only to a person who may read the unpublished content of the
> site.

The role does not give access to the files of a held submission. The download needs a
[second role](#the-file-access).

To give a person the role, grant `formidable-quarantine-manager` to the user or the group on the site.

The module checks the permission on the site in the live workspace, so the site must be published once for its live
node to exist. After that, a grant and a removal of the role both apply from the next login of the user, with no
publication: the platform writes the role of a site to the live workspace too. A server administrator
manages the quarantine of every site.

When the role exists, the module does not change its access. It adds back `formidableQuarantineManage` if the role
lacks it, and nothing else. A role without privileged access still reaches the API of the quarantine, but its holder
cannot open the manager screen in jContent.

## The file access

By default, no file leaves the quarantine before the release. A reviewer sees the name, the type, the size and the
verdicts of each file. To let a reviewer download a file, three conditions must be true:

- The effective file access of the form is `download`.
- The reviewer has both roles on the site: `formidable-quarantine-manager` and `formidable-quarantine-file-access`.
- The submission is in **Needs review**, and the bytes of the file are still there.

The module creates the site role `formidable-quarantine-file-access`, with the title **Quarantine file access**, when
the role is missing. The role grants `formidableQuarantineFileAccess` alone, with no privileged access. The module
never changes this role once the role exists. Grant the role on the site next to the manager role. A grant and a
removal apply from the next login of the user, as for the manager role.

### The setting `fileAccess`

The setting `fileAccess` has three levels. The effective value is the lowest of the three:

| Level | Where | Default | Applies |
|---|---|---|---|
| Platform | `fileAccess` of `org.jahia.modules.formidable.quarantine.files` | `none` | At once. |
| Site | **File access of the reviewers** in the site settings | Empty: the platform value | When the site settings are saved. |
| Form | **File access of the reviewers** in the quarantine policy | Empty: the site value | When the form is published. |

The platform value is a ceiling: a site and a form can lower it, and cannot raise it. A stored value that is not
`none` or `download` reads as `none`, with a warning in the log. A value that cannot be read refuses the download.

To turn on the download for one form:

1. Set `fileAccess=download` in `org.jahia.modules.formidable.quarantine.files`.
2. Leave **File access of the reviewers** empty in the site settings, or set it to **Download**.
3. Leave **File access of the reviewers** empty in the quarantine policy of the form, or set it to **Download**.
4. Grant `formidable-quarantine-file-access` to the reviewer on the site.

The manager screen shows a warning before each download. Each download writes a record to the audit of the
submission, with the user, the file and the time. Before it sends a byte, the module computes the SHA-256 of the
file again. If the file changed since the submission, the module refuses the download.

## The exports

A site export and a whole-platform export leave the quarantine tree out. The export of a single node by root, such as
the site node with its live content, still holds it. An export file made with an earlier version of the module, with
its live content, holds the values, the sensitive values and the files of each held submission, and an import of that
file creates the tree again. Delete such files, or protect them as the quarantine itself.

## The review digest

After a run that moved submissions of a site to review, the module sends an e-mail to each manager of the site. A
run that moved no submission to review sends nothing. A manager operation sends no e-mail.

A manager is a user who holds the [manager role](#the-manager-role) on the site, directly or through a
group. The e-mail goes to the e-mail address in the profile of the user. Each manager gets an e-mail of their own, so
no manager sees the address of another. These users get no e-mail:

- a user with no e-mail address in their profile;
- a user whose account is locked;
- a user who turned off the e-mail notifications in their profile;
- the members of `guest`, `users` and `site-users`, when the role is granted to one of these groups;
- a server administrator who does not hold the role on the site.

No setting of the site adds a recipient. To send the digest to a shared mailbox, give the address of that mailbox to
a user, and grant the manager role to that user.

The e-mail names the site and the number of submissions that entered review. For each submission, the e-mail gives
the title of the form, the time of the submission in UTC, and the reason code, such as `FILE_WITHHELD`. The list
stops at `maxEntries` submissions and gives the number of the others. The e-mail contains no submitted value, no file
name and no field name.

The e-mail is in the default language of the site, or in English for a language that the module does not
translate. A link opens the manager screen of the site. The server of the link is:

- the scheme, the host and the port of `serverUrl`, when it is set;
- else `https://` and the server name of the site.

Set `serverUrl` when users reach Jahia through a proxy, over `http`, or on another port. A `serverUrl` with a user
name is refused, with a warning. A site with no server name and no `serverUrl` gets an e-mail with no link.

To set up the digest:

1. Configure and enable the mail server of Jahia. The module sends the e-mail through the mail service of Jahia,
   from its default sender.
2. Grant the [manager role](#the-manager-role) to the users or the groups who review the held submissions.
3. Check that each manager has an e-mail address in their profile.

If the mail service is missing or not enabled, the module sends no e-mail and logs it once. The run is not affected
when the digest fails.

## The manager screen

The manager screen is in jContent, in the accordion **Additional**, under the entry **Quarantine**. Its address is
`/jahia/jcontent/<site>/<language>/apps/formidableQuarantine`, after the context path of Jahia. The entry shows only
on a site that has the module, and only to a user with `formidableQuarantineManage` on that site.

The list shows the held submissions of the site:

- The number of submissions in each state.
- A filter by state, and a filter by form.
- The time of the submission, oldest first or newest first.
- The form, the state, the number of attempts, the reason and the files of each submission.

The detail of a submission shows its files with each check of the list of the form, in its order, the decision, and
the audit. A check with a verdict shows it. A check with none says why: it does not apply to the file, an earlier
check has not passed the file, the submission was decided before its turn, the run has not called it yet, no service
handles its type, or its status cannot be told, because its service could not say whether it applies or its recorded
verdict was not found, in which case the log of the server names the check. The list is the one of the live form now: a check removed since the run shows its verdict after the list. When
the form was deleted, or its list cannot be read, the detail says so and shows the recorded verdicts alone. It shows
the public values when the form sets **Show the values to the managers**. It shows the names of the sensitive fields,
and never their values.

The detail offers only the operations that the state of the submission allows:

| Operation | Offered when | What it does |
|---|---|---|
| **Retry** | The submission is in **Needs review**. | The run checks the submission again. The attempts start over. |
| **Release** | The submission is in **Needs review**, its form still exists, and no action after release failed. | The actions after release receive the values and the files with no further check. The screen asks for a confirmation. |
| **Resume** | An action after release failed, or a release stopped in **Releasing**. | The actions after release run again, from the action that failed. |
| **Reject** | The submission is in **Needs review** or **Releasing**. | The module deletes the values and the files. The screen asks for a confirmation, and the reject cannot be undone. |
| **Download** | The [file access](#the-file-access) allows it. | The browser saves the file after a warning. The state does not change. |

Under the policy **Delete the files and release the values**, a reject in **Needs review** releases the values alone
instead. The policy applies only if no action after release ran yet. Each operation writes a record to the audit, with the user and the
time.

## The states of a held submission

| State | Screen label | Meaning |
|---|---|---|
| `held` | Held | The module stored the submission. No check ran yet. |
| `checking` | Checking | The run asked the checks, and waits for an answer or for the next attempt. |
| `releasing` | Releasing | The actions after release run. |
| `needsReview` | Needs review | No check could decide, or an action after release failed. A manager decides. |
| `completed` | Completed | The actions after release ran. |
| `rejected` | Rejected | A check failed a file, a setting of a check asked for a reject, or a manager rejected the submission. |

When a submission is **Completed** or **Rejected**, the module deletes its values and its files. The record and the
audit stay until the [purge](#the-scheduled-run-and-the-purge).

### The reasons of a review

A submission in **Needs review** carries the reason code of the decision that sent it there. The manager screen and
the [review digest](#the-review-digest) show this code.

| Reason | When the module sends the submission to review |
|---|---|
| `NO_CHECK` | The **Quarantine checks** list of the form is empty. |
| `NO_FILE` | The held submission holds no file. |
| `QUALIFIER_MISSING` | The list names a check type that no deployed module serves. The list does not run. |
| `IN_PROCESS_FIRST` | An in-process check would read a file before a remote check passed it. The check comes before the first remote check that applies to the file, or no remote check applies to the file. `allowInProcessFirst` is `false`, and the list does not run. |
| `FILE_WITHHELD` | No check of the list applies to a file. |
| `INCONCLUSIVE` | A check answered **Inconclusive**, and its setting `onInconclusive` is `review`. With `reject`, the module rejects the submission. |
| `UNAVAILABLE` | A check answered a failure that the run may not retry, and its setting `onUnavailable` is `retry`. With `reject`, the module rejects the submission. |
| `ATTEMPTS_EXHAUSTED` | The submission reached `maxAttempts`. A check kept failing with a retryable failure or stayed pending, or the run kept failing before the checks ran. |
| `FORM_GONE` | The form of the submission was deleted, so the run cannot read its checks. |
| `SCAN_STATUS_TAKEN` | Every check passed, but a field of the form has the name of the scan status of the policy. |
| `INTEGRITY_FAILED` | At the release, the bytes of a file differ from the SHA-256 of intake. |
| `ACTION_FAILED` | An action after release failed. A resume starts again from that action. |

## Troubleshooting

### The error codes of the GraphQL API

An operation or a purge that the API refuses answers a GraphQL error with a code in `extensions.code`. Nothing ran.

| Code | Cause |
|---|---|
| `CONFLICT` | The state of the submission no longer allows the operation, or a run works on the site. Reload the submission. |
| `NOT_FOUND` | The site has no held submission with this identifier, or the user does not manage the site. |
| `FORBIDDEN` | The request needs a right that a manager does not have. The purge is for server administrators only. |

An error with no code is a failure, and the operation may have run. The server log gives the cause. A user who does
not manage the site gets `null` for `formidableQuarantine`, as for a site that does not exist.

### The answers of the download

The download is `POST /modules/formidable-quarantine/download`. A refused download sends no byte:

| Status and code | Cause |
|---|---|
| 404 `NOT_FOUND` | The site, the submission or the file does not exist, or the user lacks a permission. |
| 403 `NOT_ALLOWED` | The effective file access of the form is not `download`. |
| 409 `NOT_IN_REVIEW` | The submission is not in **Needs review**, or the bytes of the file were deleted. |
| 409 `CONFLICT` | A run, an operation or another download worked on the site for more than 2 seconds. Try again. |
| 422 `INTEGRITY_FAILED` | The file changed since the submission. The audit records the refusal. |
| 403 `FORBIDDEN`, 415 `UNSUPPORTED_MEDIA_TYPE` | The request did not come from the manager screen of this server. |
| 400 or 413 `BAD_REQUEST` | The body of the request is not valid. |
| 500 `FAILED` | The repository failed, or a setting or a permission could not be read. |

### The common log lines

| Log line | Meaning |
|---|---|
| `The job formidable-quarantine-run is scheduled every 60 seconds` | The scheduled run started on the processing server. |
| `The job formidable-quarantine-run runs on the processing server only: this server does not schedule it` | This server is not the processing server. No run starts here. |
| `The job formidable-quarantine-run is off: its period is 0 seconds` | `periodSeconds` is `0`. No check runs. |
| `Held a submission of form <id> at <path>: ...` | The module stored a submission. |
| `Run of the quarantine of site <site>: <n> held submissions processed` | A pass of the run ended on the site. |
| `Run of the quarantine of site <site> skipped: another run holds its lock` | Another server runs the site. The next call tries again. |
| `Held submission <path>: the checks stopped on <reason> (item <item>, check <check>)` | The run rejected the submission or sent it to review, with that reason. |
| `Held submission <path>: check <check> threw <class> instead of answering` | The check module failed. The run treats it as a retryable failure of the check. |
| `Held submission <path>: check <check> did not answer within <limit>, a retryable failure` | The service of the check is slow or blocked. The run goes on, and tries the file again after the back-off, or rejects it when the check has `onUnavailable=reject`. If every call times out, check the service, or raise `checkTimeoutSeconds`. |
| `Run of the quarantine of site <site> stopped after <n> held submissions: every thread of the checks is busy with a call that did not return` | Calls of checks that ignore their time limit keep every thread of the checks. No attempt is counted, and the next run tries again. Fix the time-outs of those checks, then restart the module to free the threads. |
| `Held submission <path>: the bytes of <item> differ from the SHA-256 of intake, the release is refused` | The file changed. The submission goes to review with `INTEGRITY_FAILED`. |
| `Held submission <path>: the actions after release stopped, to resume from index <n>: ...` | An action after release failed. A manager can resume the release. |
| `Review digest of site <site>: the mail service is not configured or not enabled, no e-mail` | The mail server of Jahia is off. |
| `Review digest of site <site>: no manager of the site has an e-mail address, no e-mail` | Grant the manager role, or enter an e-mail address in the profile of a manager. |
| `Review digest of site <site>: the e-mail addresses of <n> managers are not addresses, left out` | Correct the e-mail address in the profile of each manager. |
| `Review digest of site <site>: the e-mail to a manager failed with <class>` | The mail service refused one e-mail. The other managers still get theirs. |
| `Review digest: serverUrl is not an http or https URL with a host and no user, ...` | Correct `serverUrl`. The link uses the server name of the site. |
| `The fileAccess of <level> is not none or download: it reads as none` | Correct the stored value of `fileAccess`. |
