# Quarantine of the uploads: the module `formidable-quarantine`

This document is the design of the optional module `formidable-quarantine`. The module holds the uploads of a form,
runs checks on them after the request, and releases or rejects each submission. The engine side of the hold is in
[Form submission flow](form-submission-flow.md#the-hold-of-the-uploads), which this document does not repeat.

The design rests on two decisions:

- [ADR 0002](../adr/0002-a-switch-on-the-form-holds-its-uploads-until-release.md): a switch on the form holds its
  uploads, and an extension module provides the hold.
- [ADR 0003](../adr/0003-jahia-ships-the-quarantine-hold-as-an-optional-module.md): Jahia ships that hold as an
  optional module, and a customer writes only a check.

The module `formidable-quarantine` holds the hold, the quarantine tree, the run of the checks, the release and the
operations of a manager. Its code came from the test module `formidable-test-module-quarantine`, which keeps no hold
and writes no quarantine tree. The test suite reaches the module in two ways:

- It reads the quarantine, runs the operations and the retention through the GraphQL API of the module
  ([The GraphQL API](#the-graphql-api)), as the manager screen does.
- The test module keeps its stub checks, the control of the stubs, and a run-now endpoint. The exported package of
  the module offers a runner next to the check API. The run-now endpoint starts a run through the runner, and writes
  nothing under the tree itself.

## Building blocks

```mermaid
flowchart LR
    subgraph engine["formidable-engine"]
        SH["SubmissionHold contract"]
        DA["DeferredActions service"]
    end
    subgraph module["formidable-quarantine"]
        API["Check API, exported"]
        HOLD["Hold"]
        RUN["Run and chain"]
        STORE["Quarantine store"]
        OPS["Manager operations"]
        GQL["GraphQL API and download"]
        UI["Manager screen in jContent"]
        ALLOW["Allow-list check"]
        DIG["Review digest"]
    end
    CHK["Check module of a customer"]
    TEST["formidable-test-module-quarantine"]
    MAIL["Mail service of Jahia"]
    RUN -- "hands the report of a pass" --> DIG
    DIG -- "sends one e-mail per site" --> MAIL
    HOLD -- "implements" --> SH
    HOLD -- "writes the submission" --> STORE
    RUN -- "reads and updates" --> STORE
    RUN -- "hands one file" --> API
    RUN -- "releases the submission" --> DA
    OPS -- "moves the state, writes the audit" --> STORE
    GQL -- "calls, after the permission check" --> OPS
    GQL -- "reads the bytes and writes the audit of a download, after both permission checks" --> STORE
    UI -- "queries, mutations and the POST of a download" --> GQL
    ALLOW -- "implements" --> API
    CHK -- "implements" --> API
    TEST -- "stub checks implement" --> API
```

| Name | Responsibility |
|---|---|
| Check API | The exported, versioned package that a check module compiles against. It is the one extension point of the module. |
| Hold | The `SubmissionHold` service of the module. It decides whether it owns a form, stores the submission and returns. |
| Quarantine store | The quarantine tree in the repository: the held submissions, their values, their files, the outcomes and the audit. |
| Run and chain | The scheduled run. It finds the due submissions, asks the checks, and concludes: release, review or reject. |
| Manager operations | Retry, release, resume and reject, each allowed by the state machine and written to the audit. |
| GraphQL API and download | The API of the manager screen. A resolver checks the permission of the user on the site before every read and every operation. The download of a held file is a servlet beside it, which checks both permissions of the file access ([File access by a reviewer](#file-access-by-a-reviewer)). |
| Manager screen | A jContent route of a site that has the module, for a user who holds `formidableQuarantineManage` on the site: the held submissions with their counts per state and their filters by state and by form, the detail of a submission, and the operations that the API allows, Release and Reject after a confirmation. It reads and changes the quarantine through the GraphQL API, so a user who does not manage the site sees no submission. When the API allows it, the detail offers the download of each file, after a warning, through the download servlet ([File access by a reviewer](#file-access-by-a-reviewer)). |
| Review digest | After a pass that moved submissions of a site to review, one e-mail to each manager of the site, with no value of a submission. |
| Allow-list check | The check that the module ships. It reads only the metadata of a file, and applies to every file. It answers `PASS` when both the extension and the MIME type of the file are on its two lists, and `FAIL` otherwise. |

## The check API

A check is a service that qualifies one file, and a node type that a form lists in its "Quarantine checks" zone.
A check module provides both, and nothing else:

- The node type declares `fmdbmix:qualifier`, so the Page Builder offers it in the checks zone.
- The service registers under the check API and names the node type it serves.
- A check receives the metadata of the file and its settings. A check that reads bytes also receives a stream of
  the bytes, and a `METADATA` check receives no stream. A check never receives a node of the repository.
- The stream reads the binary of the repository as the check reads it, with no copy of the file in memory. The run
  calls the checks in batches, with at most one call for each file in a batch. When a batch holds a call that reads
  bytes, the run opens a session of the repository for the whole batch. The run closes the session after the last
  call.
- A file opens a stream only while the session of a batch is open. A stream reads only until its batch ends. A file
  that the check keeps can open a new stream during a later batch of the same run that opens a session.
- The API of the managers also calls `appliesTo` of each check of the list, at each read of the checks of a held
  submission, to say why a check has no outcome. The file it passes has its bytes closed, as in the run, and its
  bytes may be gone. A failure of `appliesTo` there changes nothing but the status that the detail shows.
- A check gives one of three answers:
  - a verdict, `PASS`, `FAIL` or `INCONCLUSIVE`, with a reason code and an optional short text, its `detail`. From
    version 1.1.0 of the check API, the run stores the detail with the last outcome of the check, and the manager
    screen shows it as plain text to every manager of the site. The store keeps at most 500 characters
    (`OutcomeRecord.detailOf`), with each run of white space, control or bidi characters made one space, and keeps
    no blank detail. The detail stays after the release, until the retention purges the held submission. So a check
    puts its own result only in it, such as the name of a malware family, and never a submitted value, a file name
    or a part of the file;
  - a ticket that the run polls later;
  - a failure, retryable or not, when the check could not answer. Its setting `onUnavailable` then decides.
- The run calls `submit` and `poll` on a thread of a small pool, and waits for each call up to `checkTimeoutSeconds`,
  2 minutes by default and at most half of `lockLeaseSeconds`. A call past the limit is a retryable failure with the
  reason `check.timeout`. The run interrupts the thread and goes on with the next submission, so a call that never
  returns no longer holds the locks of the site. After a time-out, the pass of the submission calls no other check and
  opens no other session: the call left behind may still read the bytes, and once the batch ends, it can open no stream.
  A `poll` past the limit keeps its ticket. A `submit` past the limit has none, so the next attempt submits the file
  again. A check with `onUnavailable=reject` rejects the file on a time-out, as on any other failure. A check that
  ignores the interrupt keeps its thread until it returns. The pool serves every site: a call waits up to one second for
  a thread, because a thread hands its answer to the run before it waits for the next call. When no thread comes back,
  every thread is still busy with such a call, so the call is not made, and the pass of the site stops with no outcome,
  as it does when the module stops or the run is interrupted. A call runs with the context class loader of the run, and
  inherits no thread-local value. `appliesTo` runs on the thread of the run, with no limit, and makes no remote call.
- A check declares its scope:
  - A `METADATA` check reads the name, the detected MIME type and the size of the file, and never a byte. The run
    hands it a file whose stream cannot be opened.
  - A `REMOTE` check sends the bytes out of the JVM.
  - An `IN_PROCESS` check reads the bytes inside the JVM.
- The chain refuses a list where an `IN_PROCESS` check reads a file before a `REMOTE` check passed it. A `METADATA`
  check can stand at any place in the list.
- The run records an outcome for the bytes it was given for. A check that reads bytes judges the bytes, so two files
  with the same bytes share its outcome. A `METADATA` check judges the name and the type. Its outcome counts
  only for a file of the same bytes, the same name and the same detected MIME type.

The settings of a check come from its node. The run reads the node and gives the check its common settings
(`onInconclusive`, `onUnavailable`) and its own properties as a map:

- The map holds the properties that the type of the check declares or inherits, and that the node holds.
- It leaves out the properties of the platform, whose names start with `jcr:`, `j:` or `mix:`, and the two common
  settings.
- Each property maps to the list of its values as strings. A single property has a list of one value.

### The allow-list check

The module ships one check, the node type `fmdbq:allowListCheck` and its service `AllowListQualifier`:

- It has the scope `METADATA` and applies to every file.
- It has two lists, `extensions` and `mimeTypes`. It answers `PASS` when the extension of the name of the file and
  the MIME type of the file are both on the lists. Case does not matter, and neither do the parameters of the MIME
  type.
- It answers `FAIL` otherwise, with the reason `allowList.extensionRefused` or `allowList.mimeTypeRefused`. The
  `onFail` setting of the quarantine policy of the form then decides, as for a `FAIL` of any check. `reject`, the
  default, rejects the submission. `releaseValues` deletes the files and releases the values alone, when no action
  after release ran yet.
- Both lists are mandatory. A check whose list holds no entry is a mistake of the setup, not a refused file. It
  answers a failure that no retry mends, `allowList.notConfigured`, and the submission goes to review with its data.

Its `PASS` means only that the type of the file is allowed. With the allow-list check alone in the list, every file
of an allowed type is released with no scan. A scanner therefore comes after the allow-list check. The help text of
the check says so in the Page Builder and in the content editor.

The check API follows semantic versioning, and `api/package-info.java` declares the version of the package. A check
module outside the repository compiles against this package. ADR 0003 decides that the build compares the exported
package with its last release. The comparison needs a released artifact of the module, and a production tag is not
one. The first released artifact is the release 1.0.0. No pom of the repository configures the comparison
yet, so a reviewer checks each change to `org.jahia.modules.formidable.quarantine.api` by hand, with these rules:

- `Qualifier` is marked `@ConsumerType`, because a check module implements it. A new method of `Qualifier` with no
  default body breaks every check module. The bundle of the check module still resolves, and the run fails with an
  `AbstractMethodError` when it calls the method.
- `QuarantinedFile` and `QuarantineRunner` are marked `@ProviderType`, because only Jahia implements them. A new
  method of these types breaks no check module.
- A removed or changed public signature of any type of the package breaks a check module that calls or implements it.
- A change that breaks a check module raises the major version in `package-info.java`.
- An addition that a check module does not have to implement raises the minor version. A default method and a method
  of a `@ProviderType` type are such additions.

## Ownership of a form

The hold of this module ranks 100 ([The hold service](form-submission-flow.md#the-hold-service)). It reads only the
repository to decide whether it owns a form. The check services that are registered at that moment play no part:

| The form | The hold of the module |
|---|---|
| The site of the form has the module. | It owns the form and stores the submission, whatever the "Quarantine checks" list holds. |
| The site of the form does not have the module, and another hold ranks below it. | It hands the submission to the next hold below its ranking. |
| The site of the form does not have the module, and no other hold ranks below it. | It refuses the submission with FMDB-018, before any action of the request runs. |
| The hold cannot read the form or its site. | It refuses the submission, before any action of the request runs. |

- The engine asks the hold whether it takes the form (`admit`) before the first action of the request, and hands
  it the submission (`hold`) once the actions ran. Both calls apply the rows of this table, so a form that no hold
  takes is refused with nothing stored and nothing sent. A hold can still refuse in `hold` when its store fails.
- An empty list sends the submission to review at the run. So does a check type that no check service serves at
  the time of the run, because the run never skips a check type.
- A check module that redeploys changes the owner of no form. Its submissions stay held, and a manager retries them
  once the check service is back.
- A site that lists this module, or a known module that depends on it, has the module, whatever its other modules.
  A module of the site that the platform does not know, such as a check module that is not deployed, makes the hold
  refuse the submission only when no known module of the site brings this module. The hold never hands that
  submission to another hold, because the unknown module could depend on this module.
- A hold that wants some forms ranks above 100, such as a broker outside Jahia. It claims a form by the check
  types of its list, and hands any other form to the next hold.
- A hold hands a form only to a hold of a lower ranking. A hold of the same ranking never receives a handed-off
  form, because two holds of one ranking would hand a form to each other. The hold of this module and the sample hold
  compare with the ranking they are bound with, so a ranking that a configuration sets counts.
- The sample hold of `formidable-test-module-samples-java` ranks 200. It claims only the forms whose list holds
  `fmdbsample:sampleCheck`, and hands every other form down to the hold of this module.

## Runtime

### Intake

The hold stores the public values, the sensitive values, each file and the SHA-256 of each file, then returns.

### The scheduled run

```mermaid
sequenceDiagram
    autonumber
    participant Q as Scheduler (processing server)
    participant R as Run
    participant S as Quarantine store
    participant C as Checks
    participant D as DeferredActions (engine)
    participant G as Review digest
    Q->>R: fire at the configured period
    R->>S: take the cluster lock
    R->>S: read the due submissions
    loop each due submission
        R->>C: submit or poll each file that a check still owes
        C-->>R: verdict, ticket or failure
        R->>S: write each outcome
        alt every applicable check passed every file
            R->>S: compute each SHA-256 again and compare
            R->>D: run the actions after release, with a checkpoint after each action
        else a check failed a file
            R->>S: reject, or release the values alone when the form asks for it
        else no verdict can release the submission
            R->>S: move the submission to review
        end
    end
    R->>S: release the cluster lock
    R->>G: hand the report of the pass, which mails the managers of the site when submissions entered review
```

- The scheduler calls the run at the period of the configuration of the run, `periodSeconds`, 60 seconds by
  default. A period of 0 turns the scheduled run off, and only "run now" runs the checks then. A change of the
  period applies at once.
- Each call makes one pass over each site that has a quarantine tree. The scheduler never starts a call while the
  call before runs.
- A submission is due when its state is `held` or `checking`, with no next attempt or a next attempt reached.
- A pass reads only the due submissions of the site. Three queries of the search index select them, the same
  queries that the scheduled run uses to look for a due submission ([The lock of the run](#the-lock-of-the-run)). A
  "run now" that ignores the schedule runs the same three queries, with any next attempt in place of one that has
  come. A "run now" of one form adds the form to each query. The pass reads none of the completed or rejected submissions that the retention keeps, so its cost
  follows the number of due submissions, not the traffic.
- A pass takes `maxSubmissionsPerPass` due submissions at most, 500 by default. It takes first the submissions with
  no next attempt, oldest first, then the submissions whose next attempt comes first. Each query reads that many
  rows at most. A submission that the pass tried and left in `held` or `checking` gets a next attempt in the
  future, so it comes after the submissions never tried, and the next pass, one period later, takes the rest. This
  holds for a repeated "run now" that ignores the schedule too. The pass runs its
  submissions form by form: each form at the place of its first submission in that order, and within a form in
  that order. Before it runs a submission, the pass checks it again by the rule of a due submission, and skips it
  when the submission is no longer due.
- The queries name the tree of a site in a string literal of JCR-SQL2, where a quote of the site key is doubled.
  So they read the tree of any site, whatever the length and the characters of its key. A run asked for a key that
  is not one plain name of a node fails before it takes a lock: an empty key, `.`, `..`, a key with whitespace at
  either end, a control character, a character that XML refuses, or one of `/ : [ ] | * { }`.
- The search index of a server sees a submission that another server of the cluster saved only after a moment. A
  pass that runs in that moment leaves the submission to the next pass, one period later.
- A pass that brings no new verdict waits for the back-off. The delay after the first attempt is
  `backoffInitialSeconds`, 60 seconds by default. The delay grows by `backoffFactor`, 2 by default, at each
  attempt, up to `backoffCapSeconds`, one hour by default. When the attempts reach `maxAttempts`, 10 by default, the
  submission goes to review with the reason `ATTEMPTS_EXHAUSTED`.
- A pass that fails, such as on a check list it cannot read, and leaves the submission in `held` or `checking` counts
  as an attempt and waits for the back-off too. It counts as a pass with no new verdict does: one more attempt, or
  the first one when the pass brought a new `PASS` before it failed. When the attempts reach `maxAttempts`, the
  submission goes to review with the reason `ATTEMPTS_EXHAUSTED`, with no item and no check. A decision that a pass
  wrote before it failed, such as a reject whose deletion failed, stays instead, and the next pass applies it again.
  Otherwise the failed pass decides nothing: the next pass that runs the checks decides.
- A file that no check of the list applies to goes to review with the reason `FILE_WITHHELD`.
- After each pass that moved submissions of a site to `needsReview`, the module sends the review digest of the
  site ([The review digest](#the-review-digest)).
- After `completed` or `rejected`, the store deletes the values and the bytes. The record of the submission and its
  audit stay until the retention deletes them ([The scheduled purge](#the-scheduled-purge)).

### The lock of the run

Locks narrow the window in which two runs, or a run and an operation, work on one submission. The guard is the
compare-and-set of every state move:

- **Compare-and-set.** A move of the state reads the stored state in the session it saves with, and writes the new
  state only when the stored state is still the state the mover read. A concurrent save of the same held submission
  is refused by the repository. So a submission enters `releasing` from `checking` or `needsReview` once, and its
  actions after release run once. A run skips a submission that another run or an operation moved first, and
  reports it with the error `moved by another run or operation`. An operation answers a conflict.
- **The lock of the site in one server.** A pass of the run holds the lock of its site in the JVM for the whole
  pass, and so does an operation of a manager. An operation waits 2 seconds at most, then answers a conflict, "a
  run is in progress, retry". A pass of another site does not hold it back.
- **The lock of the run in the repository.** A pass takes the lock of the run of the site before it reads the held
  submissions of the site. The lock keeps one pass at a time on a site across the cluster:
  - The lock is the node `runLock` under the root of the quarantine tree of the site. It stores the owner of the
    lock and the end of its lease. The lock service grants no lease that it did not write: it refuses the lock of a
    site with no tree, and a lease whose tree went cannot be extended. It refuses a site key that is not one plain
    name of a node, and so does "run now", as the queries state.
  - A pass on a site with no tree, or with no form in its tree, answers an empty report and takes no lock. When an
    intake creates the tree during that check, that pass ran on nothing, and the next pass takes the lock.
  - The owner is the identifier of the server (`cluster.node.serverId`), a token that each start of the lock
    service draws, and a token of the holder. Each pass is an owner of its own, even in one server.
  - An owner takes the lock when no owner holds it, or when its lease ended. Two owners that take the lock at the
    same moment both write the node: the repository saves the first write and refuses the second, so the second
    owner does not get the lock.
  - The lease lasts `lockLeaseSeconds`, 10 minutes by default. Before each submission, and before each call of a
    check and of the actions after release, a pass checks that its lease is still valid, and extends it once half
    of the lease has gone by. A call of a check lasts `checkTimeoutSeconds` at most, which is half of the lease at
    most, so a call never outlives the lease that the pass extended before it. A pass that lost its lease, or cannot extend it, stops before the call. Its report of
    what it already did comes with the stop: "run now" answers a conflict that names the stop and carries that
    report, and the scheduled run logs it.
  - The pass releases the lock when it ends, even after a failure. When the module stops, the lock service
    releases each lease it granted, and grants no lease any more: a pass of the old start that is still under way
    stops before its next submission or call. A server that stops with no release keeps the lock until the lease
    ends.
  - A scheduled run takes the lock of a site only when the site holds a due submission, which it finds with no
    write: the three queries of a pass, for one row at most, look for a due submission. There are three queries
    because the query engine of Jahia drops an OR that holds a NOT. One finds a submission whose next attempt has
    come, and one for each state finds a submission with no next attempt. A scheduled run that does not get the lock skips the site until its next
    call. "Run now" answers "a run is in progress" instead.
- **The operations in a cluster.** An operation on another server does not take the lock of the site of this
  server. A release, a resume and a reject that releases the values alone, which run the actions after release, and
  a reject of a submission in `releasing`, take the lock of the run of the site in the repository for their duration, with the lease of
  `lockLeaseSeconds`, which a release checks before its actions and extends as a pass does. A release whose lease
  is lost stops before its actions, which do not run, and answers a conflict. So a resume of a
  release that stopped never runs beside a release under way, on any server. A retry resets the attempts, drops
  the outcomes that are not a `PASS` and moves to `checking` in one compare-and-set save, so a stale retry changes
  nothing. Any other operation relies on the compare-and-set.

### The review digest

After a pass of the run of a site, the module sends the digest to each manager of the site when at least one
submission of the pass entered `needsReview`. A pass that moved none sends nothing.

- A manager is a user who holds the site role `formidable-quarantine-manager` on the live site node, directly or
  through a group at any depth ([Permissions](#permissions)). The grant that opens the manager screen is the only one
  that names a recipient, so a user who can edit the site settings, such as an editor, cannot add one. For each
  principal, the nearest entry for the role decides: a denial on the site cancels a grant that the site inherits. The
  grants on the live site node decide, as they decide the access to the manager screen.
- A grant to `guest`, `users` or `site-users` names no recipient: Jahia implies their members and lists none. A server
  administrator receives the digest only through the role.
- The address is the e-mail address of the profile of the user. A user with no address, a locked account, or the
  e-mail notifications turned off in the profile receives nothing. The module leaves out an address that is not one,
  or whose local part starts, ends or doubles a dot, which the mail service refuses, and sends each address once,
  whatever its case. A site with no manager that has an address gets no e-mail.
- Each address gets an e-mail of its own, with that address alone in `To:`, so no recipient learns who else receives
  the digest. A blind copy would keep every address in one message, which a mail server or an archive may log, and
  one address that the server refuses would fail the e-mail of all. A failure to send to one address is logged with
  the class of the failure, and the next address still gets its e-mail.
- It names the site and the number of submissions that entered review. For each submission, it lists the title of
  the form, the time of intake in UTC and the reason code of the decision, such as `FILE_WITHHELD`. The list stops at
  `maxEntries` of the configuration of the digest, 50 by default, and says how many more there are.
- It never holds a submitted value, a sensitive value, a file name, a field name or the path of a submission. The
  title of the form and the title of the site are content that an editor wrote: the HTML body escapes them, as every
  dynamic value.
- A link opens the manager screen of the site in jContent. Its server is the scheme, the host and the port of
  `serverUrl` of the configuration of the digest, else `https://` and the server name of the site. The context path
  of Jahia follows the server. A `serverUrl` with a user is refused, so that no credential reaches an e-mail. A
  server reached through a proxy, over `http` or on another port needs `serverUrl`. A site with no server name and
  no `serverUrl` gets a digest with no link.
- The subject and the body are in the default language of the site, from the resource bundle of the module, and in
  English for a language that the module does not translate. The e-mail has a plain text body and an HTML body. A
  form with no translation in that language is named by its node.
- The module sends the e-mail through the mail service of Jahia. When the mail service is missing or not enabled,
  the module sends nothing, and logs it once at INFO until an e-mail goes out again. A failure to read or to send is
  logged, and never fails the run.
- A pass sends its digest once it released the lock of the site and the lock of the run. So the server that ran the
  pass sends the digest, once. A pass that stopped on a lost lease, or failed, sends the digest of the
  submissions it moved before the stop. The submissions it did not reach wait for the next pass, which
  sends their digest.
- A submission that another run or an operation moved to review during the pass is not in its digest. A move to
  review that the pass made and that then failed, on its audit for example, is in it. An operation of a manager sends
  no digest.
- The digest is an optional service of the run: a digest that is missing, or whose configuration fails, sends
  nothing and never stops the run.

### The scheduled purge

The retention deletes each submission in a final state, `completed` or `rejected`, whose last change is older than
the limit, with its record, its audit and every other child. A submission in any other state (`held`, `checking`,
`releasing`, `needsReview`) is never deleted, whatever its age: it still waits for the run or for a manager. So the
tree does not grow without bound.

- The scheduler calls the retention on the processing server at the period of the configuration of the retention,
  `periodSeconds`, once a day by default. A period of 0 turns the scheduled purge off. The first call comes after
  one period, and never later than one hour after the module starts.
- Each call purges each site that has a quarantine tree, with the limit of the site.
- A purge reads only the submissions it may delete, form by form. The time of the last change is not in the search
  index, so a query selects the `completed` and `rejected` submissions taken in before the limit plus one day. The
  purge then deletes those whose last change is older than the limit. A submission changes only after its intake,
  so its last change is not earlier than its intake, unless the server that changed it has a clock behind the
  server that took it in. The extra day covers that gap. A larger gap only delays the purge of that submission, by
  the gap less one day: the limit moves forward each day, and the time of intake does not. So a purge does not read
  the submissions taken in within the limit, which are most of the tree.
- The purge reads the submissions of a form in pages of 500, oldest first, so a backlog of expired submissions
  holds one page in memory at a time. A purged submission leaves the result of the query. A submission that the
  purge leaves in place, because it changed since the limit or could not be purged, moves the start of the next
  page. A submission that another server deletes during the purge moves the result back by one, so the purge may
  pass over one submission until the next purge.
- The query names the tree of the site in a string literal of JCR-SQL2, where a quote of the site key is doubled,
  so it reads the tree of any site, whatever the length and the characters of its key.
- A form whose submissions the query cannot read is logged and named in the report that `QuarantineRetention.purge`
  returns, and the purge goes on with the other forms. The mutation `purge` of the GraphQL API does not show it.
- The limit of the platform is `retentionDays`, 30 days by default. A site can lower it with `retentionDays` of its
  site settings, the mixin `fmdbqmix:quarantineSite`. A value of a site above the limit of the platform is
  ignored, and so is a negative value. A site whose settings cannot be read keeps the limit of the platform, and
  the report of the purge says that the settings were not read: the failure is logged, and the mutation `purge` of
  the GraphQL API answers the limit `PLATFORM_UNREAD`.
- A server administrator can also start the purge of one site through the mutation `purge` of the GraphQL API
  ([The GraphQL API](#the-graphql-api)), with the limit of the site, or with `olderThanDays` for that call.

### The states of a held submission

```mermaid
stateDiagram-v2
    [*] --> held
    held --> checking: START
    checking --> checking: CONTINUE
    checking --> releasing: ALL_PASSED
    checking --> rejected: CHECK_FAILED
    checking --> needsReview: REVIEW, INTEGRITY_FAILED
    releasing --> completed: ACTIONS_DONE
    releasing --> needsReview: ACTION_FAILED, INTEGRITY_FAILED
    needsReview --> checking: MANAGER_RETRY
    needsReview --> releasing: MANAGER_RELEASE, MANAGER_RESUME
    releasing --> releasing: MANAGER_RESUME
    needsReview --> rejected: MANAGER_REJECT
    releasing --> rejected: MANAGER_REJECT
    checking --> releasing: RELEASE_VALUES
    needsReview --> releasing: MANAGER_RELEASE_VALUES
    completed --> [*]
    rejected --> [*]
```

The events `RELEASE_VALUES` and `MANAGER_RELEASE_VALUES` serve a form with `onFail=releaseValues`:

- `RELEASE_VALUES` follows a `FAIL` verdict, and `MANAGER_RELEASE_VALUES` follows a reject by a manager.
- One save deletes the bytes of every file, marks the held submission as a release of its values alone, and moves
  it to `releasing`. That save checks that the state did not change. A failure leaves the submission as it was,
  with its bytes, so the run or the manager starts the release of the values again. A later event, such as a resume
  by a manager after a failed action, has no file to release, and runs the actions with the values alone again.
- Both events apply only when no action after release ran yet. Once an action received the files, a `FAIL` and a
  reject by a manager reject the submission, and a manager can resume the release of the files instead.
- A reject by a manager of a submission whose values already went out alone rejects it.
- The decision record keeps what stopped the submission: the failed verdict, or the reason of the review that the
  manager rejected, with its item and its check. The audit names the reject of the manager and the user. A later
  failed action replaces the decision with `ACTION_FAILED`, as for any release, and the mark of the release of the
  values alone stays. The audit never states that every check passed.

### An operation of a manager

```mermaid
sequenceDiagram
    autonumber
    actor M as Manager
    participant UI as Manager screen
    participant G as GraphQL resolver
    participant O as Manager operations
    participant S as Quarantine store
    M->>UI: confirm "Release"
    UI->>G: mutation, with the site and the submission
    G->>G: check the manager permission on the site, under the session of the user
    G->>O: release, with the name of the user
    O->>S: check that the submission belongs to the site and that its state allows the event
    O->>S: move the state and write the audit record
    O-->>UI: the new state and the operations it allows
```

A user without the permission gets the same answer as for a submission that does not exist.

### The GraphQL API

The module extends the GraphQL schema of the platform (`/modules/graphql`) with one query and one mutation, both
named `formidableQuarantine(siteKey)`:

| Field | Answers |
|---|---|
| `counts` | The number of held submissions of the site in each state. |
| `forms` | The forms of the site that have held submissions, each with its identifier, its title and its number of held submissions, ordered by title. |
| `submissions(formId, states, offset, limit, newestFirst)` | A page of the held submissions of the site, or of one form, by time of intake: oldest first, or newest first when `newestFirst` is true. `limit` is 25 by default and 100 at most: a larger value reads as 100. `states` names each state once at most. |
| `submission(id)` | One held submission, or `null` when the site has none with this identifier. |
| `fileAccess` | The file access of the site: the value of the platform, lowered by the site ([File access by a reviewer](#file-access-by-a-reviewer)). A held submission answers the value of its form. |
| `canAccessFiles` | True when the file access of the site is `DOWNLOAD` and the user holds `formidableQuarantineFileAccess` next to `formidableQuarantineManage` on the site. A held submission answers it for its own files: true when the file access of its form is `DOWNLOAD`, the user holds both permissions, and the submission is in `needsReview`. |
| `operate(id, operation)` | The mutation of a manager: `RETRY`, `RELEASE`, `RESUME` or `REJECT`. It answers the submission as the operation left it. |
| `purge(olderThanDays)` | The mutation of the retention, for server administrators only. It answers the limit in days, whose limit applied (`limit`: `PLATFORM`, `PLATFORM_UNREAD` when the settings of the site could not be read, `SITE` or `CALL`), and the identifiers purged and failed. |

- The identifier of a held submission is its path below the quarantine root of its site:
  `<formId>/YYYY/MM/DD/held-<uuid>`. The API reads it below the root of the site of the request only, so an
  identifier of another site names nothing.
- A held submission answers its state, the names of its fields, its files, its decision, its audit and
  `allowedOperations`. Each file answers each check of the list of the live form, in its order, then the outcome of
  each check that the list no longer holds. A check with an outcome has the `status` `RECORDED`, its verdict and the
  `detail` that the check gave with it, if any; a check with none has a null `verdict` and `sha256`, and a `status` that says why: `NOT_APPLICABLE`, `AFTER_STOP`,
  `NOT_RUN`, `WAITING`, `NO_QUALIFIER` or `UNKNOWN`. A check after one that has not passed the file is `AFTER_STOP`;
  a check is `WAITING` while the submission is `held` or `checking`, and `NOT_RUN` once it left them. `allowedOperations` applies the rules of the operations: the state
  machine, then the decision for a release or a resume in `needsReview`.
- `publicValues` is `null` unless the form sets `showValues`. The sensitive values never appear, only the names of
  their fields.
- A page and the counts come from queries of the repository on the held submissions below the quarantine root of
  the site. The form and the states enter each query as bound values. `newestFirst` chooses between the two fixed orders
  of the query, and no value of the request enters the statement. The page reads at most 100 records. The
  `totalCount` of a page and each of the `counts` run one count query over every held record of the site that
  matches: their cost follows the number of records that the site keeps, which the retention purge bounds in
  practice. A request runs each count query once, however many aliases ask for it, and an operation or a purge
  counts again. A page leaves out a record that names another site, as the reading by identifier does; only a
  damaged tree holds one, and the counts still count it.
- `forms` runs one query of the folders of the forms below the quarantine root, then one count query per form, read
  once per request as the counts are. It binds no value: the root is its one literal. A form whose submissions the
  retention purged is left out.
- The records of the submissions of a request, their outcomes, decision, audit and values, are read in one session,
  on the first field that needs them. The checks of the files of a submission are traced on the first read of
  `checks` or `checksListed` alone, once per submission and request: the trace reads the list of the form in a
  session of its own and calls `appliesTo` of each check, so a page of the list, which reads no check, pays
  nothing. An operation reads the records and the form of its submission before it
  answers, so that a failure of that read says that the operation ran.
- The query depth and complexity limits of the GraphQL provider of the platform bound the number of aliased
  selections of a request. Aliases of `formidableQuarantine` on one site share one reading of the site: its counts,
  totals, forms and records are read once per request. The API adds no limit of its own beyond the page of 100.
- Any failure answers an error with a fixed message, but the trace of the checks: when the list of the form cannot be
  read, or the form is gone, each file answers `checksListed: false` and its recorded outcomes alone. The log line
  names the site, the path or the class of the failure, never a value. An operation that ran, and whose submission cannot be read again, answers that it ran.
- An operation or a purge refused for its submission, its state or a right answers an error whose `extensions.code`
  says why, and nothing ran. A client reads the code, never the message. An argument that the API refuses, a negative
  `olderThanDays` or a `states` list longer than the six states, answers an error with no code before anything runs. Any other error with no
  code is a failure, and the operation may or may not have run:

| Code | The request did not run because |
|---|---|
| `CONFLICT` | The state of the submission, or its decision, does not allow the operation any more, or the run holds it back. |
| `NOT_FOUND` | The site has no held submission with this identifier, or the user does not manage the site. |
| `FORBIDDEN` | The request needs a right that a manager does not have: the purge is for server administrators. |

- An operation that the run holds back answers `CONFLICT`, as a state that does not allow it does, and never the
  error of a failure: a pass of the run that holds the site, the lock of the run of the site held by another server,
  a submission that a run moved first, and a release whose lease is lost before its actions after release
  ([The lock of the run](#the-lock-of-the-run)). The last one moved a release from review to `releasing`, with an
  audit record, and ran no action after release. The manager reloads the submission.
- A request reads the file access of the site, of each form and the file permission of the user once, as it reads
  the counts. A setting or a permission that cannot be read answers an error, never `NONE` or `false`, and no file is
  downloaded.
- An audit record answers its `item` and its `reason` for a download, and `null` for any other operation.
- An audit record whose stored node has no `at` answers the time when the repository created that node, its
  `jcr:created`, and the server logs a warning. The audit lists the records in the order of writing, not by time, so
  such a record keeps its place.
- The bytes of a file never go through the API: the download is a servlet of its own
  ([File access by a reviewer](#file-access-by-a-reviewer)).

## Security

- The quarantine tree is under `/sites/<site>/formidable-quarantine/`, in the live workspace. Its root breaks the
  inheritance of the ACL and has no entry, so no site role reads it.
- The bytes of a file are a binary property of the item. They are never `jcr:data` of a file node, so no file
  servlet serves them, and no text extraction or listener reads them.
- A site export and a whole-platform export leave the tree out. Its root type extends `jmix:noImportExport`, and
  Jahia skips a node of that type with its subtree. Without the mixin, the export of a site with its live content
  would hold the values, the sensitive values and the bytes of each held submission, the bytes in base64.
  - The export of one node, such as a page or the site node from jContent, applies no such filter, and holds what its
    session reads. No site role reads the tree, but root does: an export of the site node by root, with its live
    content, holds the tree.
  - An import does not read the mixin. An export file made with an earlier version, with its live content, still
    holds the tree, and an import of that file would create the tree again. Delete such files, or protect them as the
    quarantine itself.
- The store computes the SHA-256 again before a release and before a download. The release reads each file once,
  into memory, because the actions of the engine take the bytes of a file as an array. The hash covers exactly the
  bytes that the actions receive:
  - A mismatch before a release moves the submission to review with the reason `INTEGRITY_FAILED`.
  - A mismatch before a download refuses the download and writes an audit record, or an error line when that record
    cannot be written. The submission stays in `needsReview`.
- The module reads the tree with a system session, and only after the permission check on the site node.
- The mutations of the API have no request check of their own, and no token of `jahia-csrf-guard` protects
  `/modules/graphql`. Three controls of the platform stand against a forged request:
  - The scope `formidable-quarantine` of the API security filter applies only to a request whose `Origin` or
    `Referer` is this server. A request from another site, or with neither header, gets no access to the fields.
  - The mutation is sent as a JSON POST: a page of another site cannot send that media type without a CORS
    preflight.
  - The fetch-metadata policy of `jahia-csrf-guard` refuses a write whose `Sec-Fetch-Site` is `cross-site`.
- Spec 90 sends the mutation `operate` in the shapes that a cross-site page can forge, checks each refusal and that
  nothing changes, and sends the same mutation from a page of this server as the control.
- The download, `POST /modules/formidable-quarantine/download`, is outside `/modules/graphql`, and outside the token
  check of `jahia-csrf-guard`, whose URL patterns are its actions. It takes the controls of a JSON endpoint that a
  module serves to its own screen, and
  refuses a request before it reads the body unless all of them pass:
  - The scope `formidable-quarantine` of the API security filter admits it, so only from a page of this server.
  - It carries the header `X-Requested-With: formidable-quarantine`. A page of another origin cannot add that header
    without a CORS preflight, which nothing grants. The `fetch` of the manager screen sends it.
  - Its media type is exactly `application/json`, compared on the part before its parameters. A form post cannot
    send it, and neither can `text/plain;application/json`.
  - A `Sec-Fetch-Site` that is present and is not `same-origin` is refused, a sibling site included. The
    fetch-metadata policy of `jahia-csrf-guard` refuses a cross-site write too.

  A forged download could not read the bytes it asks for. It would write a false audit record, which these controls
  refuse.
- No value of a submission appears in a log line or in an error message.
- The review digest names the form, the time of intake and the reason code of a submission, and nothing that the
  submitter wrote or sent: no value, no file name and no field name. Its HTML body escapes every dynamic value, the
  titles that an editor wrote included ([The review digest](#the-review-digest)).

### Permissions

| Permission | Grants |
|---|---|
| `formidableQuarantineManage` | The list, the detail, and the operations retry, release, resume and reject, on the forms of the site where it is granted. |
| `formidableQuarantineFileAccess` | The download of a held file, when the file access allows it. |

- The site role `formidable-quarantine-manager` gives `formidableQuarantineManage`, `jContentAccess`,
  `additionalAccordionAccess` and privileged access. The manager screen is a route of jContent, and the jContent shell
  admits only a member of the group `privileged`; a holder of a privileged site role joins it through the group
  `site-privileged` of the site. `jContentAccess` and `additionalAccordionAccess` show jContent and its accordion
  "Additional". The accordion lists the screen, and jContent mounts its route, only for a user who holds
  `formidableQuarantineManage` on the site node of the workspace of jContent. The privileged access gives the read of the drafts of the site, as an
  editor has: the access control of the site grants the role `privileged` to `site-privileged`. The role gives no
  write and no publication. It reads no node of the quarantine tree, whose root breaks the inheritance of the access
  control.
- The module creates the role with that access when the role is missing. To a site role that exists, it adds back
  `formidableQuarantineManage` when the role lacks it, and nothing else: an administrator adds `jContentAccess`,
  `additionalAccordionAccess` and privileged access to it. A role of an earlier version, granted on a form, becomes a
  site role once, and loses its privileged access then.
- Each field `formidableQuarantine(siteKey)` checks the permission on the site node of the live workspace, under the
  session of the user, before it reads anything. A site with no live node has no manager. The API, the download
  and the run accept the same site keys: any key that is one plain name of a node, of any length, so a key with a dot
  or a quote too. Any other key, such as `..`, `a/b` or a key with a control character, opens nothing: it is refused
  before any permission is looked up. A grant and a removal of
  the role both apply from the next login of the user, with no publication: the platform writes the role of a site
  to the live workspace too.
- A failure of the repository during the check answers an error, never the answer of a user who does not manage the
  site.
- The API security filter of the platform admits only privileged users to `/modules/graphql`. The role gives
  privileged access, but a role that an administrator keeps without it still manages the site. The module therefore
  ships the scope `formidable-quarantine`, which opens the two fields
  `formidableQuarantine`, the types of the module that they reach and the api `formidable-quarantine-download` of the
  download servlet ([Security](#security)), from a page of this server, and nothing else of the platform. The scope is the door, and the check of the module on the site is the lock. The filter can require a
  permission on one fixed path only, so the scope cannot require the permission on the site of the request: any user
  of a page of this server passes the door, and the module answers `null` to a user who does not manage the site. A user without the permission gets `null`, which is also the answer for a site
  that does not exist. A server administrator is a manager of every site that exists.
- The operations check the permission again on the site of the held submission, and check that the submission lies
  under the quarantine root of that site.
- The retention through the API is for server administrators only, because the retention is a setting of the
  platform.
- `formidableQuarantineFileAccess` is separate from `formidableQuarantineManage`, because releasing a submission and
  opening its file are two different rights. The download needs both on the site node of the live workspace, checked
  under the session of the user as the API checks the manager permission. A server administrator has both on every
  site that exists, as for the manager permission.
- The site role `formidable-quarantine-manager` does not grant `formidableQuarantineFileAccess`. The module creates a
  second site role, `formidable-quarantine-file-access`, that grants it alone, with no privileged access, when the
  role is missing. It never changes the role once it exists. An administrator grants it on purpose, next to the role
  of a manager.

### File access by a reviewer

The setting `fileAccess` decides what a reviewer gets of a held file:

| Value | The reviewer gets |
|---|---|
| `none` | The metadata of each file and the verdict of each check. No byte leaves the quarantine before the release. |
| `download` | A download button, for a user with `formidableQuarantineFileAccess` and `formidableQuarantineManage` on the site. |

- The default is `none`: no file is downloaded anywhere until a server administrator sets `download` in the
  configuration of the platform.
- The value of the platform is a ceiling. A site and a form can lower the value and cannot raise it: the effective
  value is the lowest of the three, and an empty setting inherits. A setting that holds another value reads as
  `none`. A setting that cannot be read is an error: the API answers an error, and the download fails with no byte.
- The site value applies once it is saved, and the form value once the form is published, as the rest of the policy
  of the form.
- A download is possible only in the state `needsReview`, for a file whose bytes are still there. It is not an event
  of the state machine: it changes no state.

```mermaid
sequenceDiagram
    autonumber
    actor R as Reviewer
    participant UI as Manager screen
    participant D as Download servlet
    participant S as Quarantine store
    R->>UI: confirm the warning
    UI->>D: POST site, submission, item, as JSON with the header of the screen
    D->>D: check the request, then both permissions on the site, under the session of the user
    D->>S: under the lock of the site: read the state, the file access of the form and the bytes
    D->>D: compute the SHA-256 of the bytes and compare it with the intake
    D->>S: write the audit record of the download
    D-->>UI: the bytes, as an attachment
    UI->>R: save the file
```

- The servlet answers each refusal with no byte and a fixed message, and never names a value:

| Answer | When |
|---|---|
| 404 `NOT_FOUND` | No site, no held submission or no item of that name, a submission of another site, or a user who lacks a permission: the same answer for all of them. |
| 403 `NOT_ALLOWED` | The file access of the form is not `download`. |
| 409 `NOT_IN_REVIEW` | The submission is not in `needsReview`, or the bytes of the file were deleted. |
| 409 `CONFLICT` | A pass of the run, an operation or another download holds the site for longer than 2 seconds, or another server moved the submission during the read. |
| 422 `INTEGRITY_FAILED` | The SHA-256 of the bytes differs from the intake. |
| 403 `FORBIDDEN`, 415 `UNSUPPORTED_MEDIA_TYPE` | The request fails a control against a forged request ([Security](#security)). |
| 400, 413 `BAD_REQUEST` | The body is not three strings of JSON, or is longer than 4096 characters. |
| 500 `FAILED` | The repository failed, or a setting or a permission could not be read. |

- The screen tells a refusal that no retry mends, with Cancel alone left, from a failure that a retry may mend:
  `CONFLICT`, `FAILED` and a network failure. A refusal of a control against a forged request, of the fetch-metadata
  policy of the platform, or of a malformed body says that the server refused the request, and to ask an
  administrator.
- The SHA-256 is computed again before a byte is sent. A mismatch refuses the download and writes an audit record
  with the reason `INTEGRITY_FAILED`. When that record cannot be written, an error line in the log names the
  submission, the item and the user, and the download is refused all the same. The submission stays in
  `needsReview`, and its decision stays.
- Each download writes an audit record before a byte is sent, with the operation `download`, the user, the item and
  the time, and the state before and after, both `needsReview`. A download whose record cannot be written sends no
  byte. Each download adds one record, so a file downloaded often grows the audit of its submission, which the
  retention purges with the submission.
- The download holds the lock of the site in the server, as an operation does, while it reads. No pass of the run and
  no operation of the same server deletes the bytes during the read. On another server, a reject deletes the bytes in
  one save: the read sees the bytes whole, or fails, and the answer is `CONFLICT`. A mismatch is read once more
  before its record is written, so that a file that another server moved or deleted meanwhile answers `CONFLICT`
  and records no integrity failure. The bytes are read into memory and sent after the lock is released.
- The response is `application/octet-stream` with `Content-Disposition: attachment`, a name in the two forms of RFC
  6266 with no control character, bidi control or path separator, `X-Content-Type-Options: nosniff`,
  `Cache-Control: no-store` and `Content-Security-Policy: sandbox; default-src 'none'`. The browser never shows the
  file inline.
- The detail of a submission whose `canAccessFiles` is true shows a Download button on each file whose bytes are
  there. The button opens a warning: the submission waits for a review, no check cleared it, the file may have
  failed a check or no check could clear it, it can harm the computer, and it opens only on a protected workstation.
  On the confirmation, the screen fetches the file and saves it through a link that it never shows. Cancel aborts a
  download that runs. A refusal shows a short sentence in the warning, and the audit names the file of each download.
- When a submission in review that has a file with bytes offers no Download button, the Files section says why in
  one plain sentence: file download is off for the submission when its file access is `none`, or the user does not
  have the role of the file access when it is `download`. The sentence names no setting. A server administrator
  downloads on every site that exists, as long as the file access allows it.

## Settings

| Level | Where | Settings |
|---|---|---|
| Platform | The OSGi configuration of the module, which a server administrator edits | The period of the run, the back-off, the lease of the lock of the run, the retention and the period of the purge, the server of the link and the cap of the review digest, and the ceiling of `fileAccess` (`org.jahia.modules.formidable.quarantine.files`, `none` by default: a PID of its own, as each concern of the platform has, so that opening the files changes no other setting). |
| Site | A property of the site, in the site settings, read in the default workspace | A lower `fileAccess`, and a lower retention of the site (`fmdbqmix:quarantineSite`). The site settings choose no recipient of the review digest: the grants of the manager role do. |
| Form | The mixin `fmdbqmix:quarantinePolicy`, a switch of the form next to the quarantine switch, read in live. It applies only while the quarantine switch is on | `onFail`, the name of the scan status and its two values, `showValues`, and a lower `fileAccess`. |

- A form without the mixin has the default policy, `onFail=reject` and no scan status. The run reads the policy of
  the form in live once when it concludes on a `FAIL` or a release, and an operation of a manager reads it once for
  a release, a resume or a reject in `needsReview`. An operation that cannot read the form refuses, and the manager
  tries again; nothing changes.
- `onFail=reject` rejects the submission ([The scheduled run](#the-scheduled-run) states what the store keeps).
- `onFail=releaseValues` runs the actions after release with the values alone, with no file, and adds the failed
  scan status to the values. A `FAIL` verdict takes this path, and so does a reject by a manager in `needsReview`.
  Another reason to reject, such as `onInconclusive=reject`, still rejects.
  [The states of a held submission](#the-states-of-a-held-submission) give the two events of this path.
- The scan status is a value that the run adds to the values of the actions after release, and not a field of the
  form. The engine skips a posted value whose name is not a field of the form
  ([Field whitelist](form-submission-flow.md#field-whitelist-step-8--step-9)). At release, the run writes the scan
  status over any value of that name. So the visitor cannot set the scan status.
- A release of the files gets the clean value, and a release of the values alone gets the failed value. An empty
  name adds no scan status.
- The name of the scan status is a letter, then up to 63 letters, digits, `_` or `-`, so that an action can write
  it as a property name. The editor refuses another name. The run ignores a stored name that does not match, with an
  error in the log, and adds no scan status.
- Before it writes the scan status, the module checks that no field of the form that posts a value, in a step or a
  fieldset too, has its name. It never writes the status over the value of a field. When a field has that name, the
  module logs an error and:
  - sends to review, with the decision `SCAN_STATUS_TAKEN`, a submission whose checks all passed;
  - rejects a submission whose file a check failed, as the default policy does;
  - refuses a release and a resume by a manager;
  - makes a reject by a manager a plain reject.

  The check runs at the run and at each operation, and not when the form is saved or published. The validation of
  Jahia at save reads only the node that changed, and a field added to the form later changes no property of the
  form node.
- `showValues` shows the public values of a held submission in the detail view. The detail view of the manager API
  reads it, so the setting takes effect with that API. The sensitive values never appear.

## Deployment

- The scheduled run and the scheduled purge start on the processing server only, on the RAM scheduler of Jahia. The
  module schedules them again each time it starts, and removes them when it stops.
- A lock in the repository keeps one run at a time on a site across the cluster
  ([The lock of the run](#the-lock-of-the-run)). "Run now" can start on any server, and takes the same lock.
- The module owns the root of the quarantine tree, `/sites/<site>/formidable-quarantine/`, of the type
  `fmdbq:quarantineRoot`. No other module writes under it.
- The module installs on the platform, and a site turns it on. The manager screen appears only on a site that has
  the module.
- The node types of the module use the prefixes `fmdbq` and `fmdbqmix`. The test module keeps `fmdbquar` for its
  stub checks ([CND module ownership](cnd-module-ownership.md)).

### The tree has no version history

The store writes the quarantine tree straight into live, and nothing publishes it. So no type of the tree is
versionable. Each type takes `jmix:unversionedBasemetadata`, as the users, the groups and the categories of Jahia
do, in place of `jnt:content`, whose `jmix:basemetadata` adds `mix:versionable`. Each new versionable node costs one
version history and its root version, each written by a save of its own. Before this change, a completed submission
had 7 of them, and the time of the writes grew with the version storage. The types keep `mix:referenceable` and
`mix:created` (`jcr:created`). The containers `checks` and `audit` accept any node type (`+ * (nt:base)`). The
change deploys over the definitions of the first release: the definitions checker of Jahia counts the swap of
supertypes as a trivial change, because `jnt:content` declares no property of its own. A list of supertypes that
names `nt:base` would be a major change, and the deploy would be cancelled.

A node of the tree has no checked-out state of its own. Jackrabbit reads that state on the nearest ancestor that
carries one, and refuses a write under a checked-in ancestor. On Jahia 8.2.4, the site node in live is not
versionable, so a new tree has no such ancestor. The checkout is a guard for a tree whose ancestor is versionable:
each write of the store (a hold, a change of a held submission, a record of the run, the lock of the run, a purge)
first checks out that ancestor (`QuarantineTree.checkOut`, Jahia's `JCRSessionWrapper.checkout`, which returns at
once when nothing is checked in).

The nodes written before this change stay as they are:

- Each one keeps `jcr:versionHistory`, `jcr:baseVersion`, `jcr:predecessors` and `jcr:isCheckedOut`, which no
  longer have a definition. The JCR layer of Jahia skips them when it lists the properties. The repository keeps
  reading `jcr:isCheckedOut` (`true`, as no node of the tree was ever checked in). A save checks only the mandatory
  items of the new type, and a removal ignores them. The module never reads these properties.
- Their version histories stay in `jcr:system/jcr:versionStorage`. Jackrabbit keeps a history when its node is
  removed, so each node that the module removed, such as a decision that was replaced, values and files after a
  release, or a purged submission, left an orphan history. Only the orphan purge of the version storage of Jahia
  removes them (`NodeVersionHistoryHelper.checkOrphaned` with deletion on). It walks the whole version storage: an
  operator plans it with the customer, after the purge of the old submissions.
