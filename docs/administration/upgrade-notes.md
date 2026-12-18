# Upgrade notes

Manual steps required when upgrading between specific versions. Most upgrades
are in-place module installs; only the transitions listed here need attention.

## Supported upgrade paths

| From | To | How |
|---|---|---|
| 0.6.x | 1.0.0 | In-place module install. Then redeploy each module that declares its own form content types, after `formidable-elements`, so that their items get the conditional display rules (see below). To be verified on a real 0.6.x instance before the release |
| 0.6.x | 0.7.0 | In-place module install. The quarantine of the uploads, `formidable-quarantine`, is a new and optional module. Install it next to the engine, and enable it on each site that uses it (see below). The upload limits are enforced, and each upload refusal has its own code (see below) |
| 0.5.x | 0.6.0 | In-place module install of the engine and the JavaScript modules. New and optional: `formidable-forms-import`, the import of the forms and results of Jahia Forms, a module of its own to install next to the engine and enable on the site that migrates, on it alone (see below). To be verified on a real 0.5.0 instance before the release |
| 0.4.x | 0.5.0 | In-place module install. At the first start the configuration moves to five files, one per theme, the settings carried over, and the 0.5.0 wave of startup migrations renames the prefixed properties (see below). Verified on a real 0.4.0 instance (2026-09-10) |
| 0.3.x | 0.4.0 | The reinstall procedure below (formidable-elements changed identity), then the 0.4.0 wave of startup migrations runs at the first start. Verified on a real 0.3.0 instance (2026-09-02) |
| 0.3.x | 0.5.0 directly | The same reinstall procedure, with the 0.5.0 artifacts: 0.5.0 still ships the 0.4.0 wave of startup migrations, so both waves run when formidable-elements deploys (step 3). Verified on a real 0.3.0 instance (2026-09-10): the engine upload is refused by the definitions check as in step 1 (bypass it), the engine-first start logs the expected `Could not migrate node` errors, the elements deploy migrates every field in both workspaces, published forms render and accept submissions, republication works |

0.6 removes both waves of startup migrations: from 0.6 on, **0.5.x is the minimum upgrade
source**, and the precondition is an outcome, not a version number — **both waves must have
run** on the instance. Starting the 0.5.x engine alone is not enough: the 0.5.0 wave only
completes when `formidable-elements` 0.5.x deploys (elements 0.4.x only requires engine 0.4,
which engine 0.5.x satisfies, so an instance can run that pair indefinitely without renaming a
property), and 0.6 drops the migration together with the prefixed definitions it reads. The
proof an administrator can look for is the engine log line
`Renamed the prefixed mixin properties of N field(s)` (see "How to check" below).

## Settings added to the configuration files

Jahia never overwrites your copy of a configuration file, so at every start the module appends to each file the
settings it does not hold, at their defaults, and logs them (`Added the settings missing from the theme's file, at
their defaults: [...]`); a value already in the file is never changed —
[Settings added by a later version](configuration.md#settings-added-by-a-later-version). Each version lists here
the settings it adds, file by file, so that you know which lines to review after the upgrade.

| Version | File (`karaf/etc/`) | Settings added |
|---|---|---|
| 0.7.0 | `org.jahia.modules.formidable.uploads.cfg` | `uploadsRequireQuarantine`, at `false`: nothing changes until you set it — [A mandatory quarantine](configuration.md#a-mandatory-quarantine). `uploadMaxPartCount`, at `1000`: a request with more parts is refused — [Upload limits](configuration.md#upload-limits) |
| 0.7.0 | `org.jahia.modules.formidable.quarantine.run.cfg`, `….retention.cfg`, `….digest.cfg`, `….files.cfg` | Four new files, shipped by `formidable-quarantine` and present only where that module is installed. The module reads them as they stand, and appends nothing to them at start. See [The files of the quarantine module](configuration.md#the-files-of-the-quarantine-module) |
| 0.6.0 | `org.jahia.modules.formidable.formsImport.cfg` | A new file, shipped by `formidable-forms-import` and present only where that module is installed: `maxFileSizeMb`. Read as it stands — the module appends nothing to it at start |
| 0.5.0 | — | None: the five files are new in this version and ship every setting |

## 0.6.x → 1.0.0: form content takes conditional display rules

**Redeploy the modules that declare their own form content types, after `formidable-elements`.**

### What changes

`fmdbmix:formContent`, the mixin of an item that is not a field, such as the rich text, now extends
`fmdbmix:formLogicElement`. The author can give such an item conditional display rules, as for a field: its editor
shows the **Conditional display** section.

### Who is affected

The developer of a module whose own types declare `fmdbmix:formContent`. A type keeps the supertypes it resolved
when its module registered it, as [Startup migrations](#startup-migrations) measured for the field actions. Until
that module is redeployed after `formidable-elements`, or Jahia restarts, the editor of its items shows no
**Conditional display** section. The types of `formidable-elements` take the new supertype when it deploys.

## 0.6.x → 0.7.0: the quarantine of the uploads is a module of its own, optional

Nothing to migrate. Install the module only on a platform whose forms keep their uploads in quarantine.

### What changes

0.7.0 adds the module `formidable-quarantine`. The module keeps the files of a form whose switch **Hold uploads in
quarantine** is on. It runs checks on the files, then releases or rejects each submission. The module also adds the manager
screen of the quarantine to jContent.

The engine works without the module. A site uses the module once you enable the module on the
site. See [The quarantine of the uploads](quarantine.md).

### Who is affected

Nobody by default. A form whose switch is off submits, stores, mails and forwards as before. A form whose switch is
on needs the module on its site, or it refuses a submission with a file with [FMDB-018](error-codes.md).

The module creates its two site roles, `formidable-quarantine-manager` and `formidable-quarantine-file-access`, only
when a role is missing. A role that exists keeps its access, and the upgrade migrates nothing. The module adds back
only `formidableQuarantineManage` to the manager role when the role lacks it. It never adds `jContentAccess`,
`additionalAccordionAccess` or privileged access to an existing role, and it never changes the file access role.

The download of a held file is off by default. The setting `fileAccess` of
`org.jahia.modules.formidable.quarantine.files` is `none`, so no reviewer downloads a file until a server
administrator sets `download` ([The file access](quarantine.md#the-file-access)).

### An earlier build of the quarantine module left version histories

This applies only to an instance that ran a build of `formidable-quarantine` from before 0.7.0. The types of its
tree then extended `jnt:content`, which is versionable. So each node of the tree got a version history in the
version storage (`jcr:system/jcr:versionStorage`), and a removed node left its history behind. From 0.7.0, no node
of the tree is versionable, and no step is needed to deploy: the module deploys over the earlier definitions, and
the nodes written before keep working.

The nodes written before keep four version properties that no longer have a definition: `jcr:baseVersion`,
`jcr:isCheckedOut`, `jcr:predecessors` and `jcr:versionHistory`. This has two visible effects, both expected and
harmless:

- The first write or removal of an old node logs one warning for each of these properties:
  `ItemManager - Fallback to nt:unstructured due to unknown property definition`. Two new outcomes of the run on
  old submissions log about 16 lines, and a purge of 17 old submissions about 1,100. The warnings change no data,
  and they stop once the retention has purged the old submissions.
- On the `values` and `sensitive` nodes of an old submission, `jcr:versionHistory` stays visible as a property,
  because their residual definition `- * (string)` matches it. The module reads only the fields that the submission
  names, so the property never reaches a manager or an action.

The histories already written stay until an administrator removes them:

1. Let the scheduled purge, or the mutation `purge`, delete the old submissions first. A history whose node still
   exists is not an orphan, and stays.
2. Run the orphan purge of the version storage of Jahia: `NodeVersionHistoryHelper.checkOrphaned` with deletion on
   (`org.jahia.services.history`). It reads the whole version storage of the platform, not only the quarantine, so
   its time grows with the size of that storage. Run it at a quiet time, after a backup, and plan it with the
   owner of the platform.

## 0.6.x → 0.7.0: the upload limits are enforced, and each refusal has its own code

Nothing to migrate. Check the forms that take files.

### What changes

- The server now enforces `uploadMaxFileCount`. Before, the setting was read but never checked, so a form took any
  number of files. A request with more files gets `FMDB-021`.
- The server accepts a file only when its content and its last extension both match the types of the field. A file
  with no extension, a file whose last extension is not one of the types (`report.pdf.exe`), and a file whose
  content Tika does not know (`random.pdf`) are refused with `FMDB-010`, on a field whose types are not `*/*`.
  See [Allowed file types](configuration.md#allowed-file-types).
- A new setting, `uploadMaxPartCount` (default 1000), bounds the parts of a request: one per value of a field,
  one per file, declared or not. A request with more parts gets HTTP 413 and `FMDB-022`.
- `FMDB-007` now means a broken or unreadable body only. A file over `uploadMaxFileSizeBytes` gets HTTP 413 and
  `FMDB-019`, and a request that grows over `uploadMaxRequestSizeBytes` while it is read gets HTTP 413 and
  `FMDB-003`. The answer of these refusals carries an `upload` object: [Formidable Error Codes](error-codes.md).
- A file field whose **Multiple files** is off takes one file. A request with a second file in that field gets
  `FMDB-020`.
- A file field can lower the size and the number of its files. The save refuses a value above the server limit:
  [Upload limits of a file field](configuration.md#upload-limits-of-a-file-field).

### Who is affected

- A form whose visitors send more files than `uploadMaxFileCount`, all file fields together, or more than 1000
  values and files. Raise the setting if that is expected.
- A form that took files with no extension, or files named after another type than their content.
- A client or a script that reads `FMDB-007` for a size refusal, or that compares the whole body of a refusal.
- A client or a script that sends several files to a field whose **Multiple files** is off.

## 0.5.x → 0.6.0: the import of Jahia Forms is a module of its own, optional

**Nothing to do on an upgrade — install the module only where Jahia Forms results are to be imported.**

### What changes

0.6.0 brings the import of the forms and results of Jahia Forms (`forms-core` 3.x) into Formidable, as a module
of its own, `formidable-forms-import`: a Java bundle, a jContent extension and one configuration file. The engine
knows nothing of it — installed alone, its Results page has no **Import** button — and an instance that never ran
Jahia Forms installs nothing. Where a site migrates, install the module next to the engine (it requires
`formidable-engine` 0.6), then enable it on that site, as any module is enabled on a site. That is the one switch
of the import: the **Import Jahia Forms results** button shows on the Results page of the sites the module is
enabled on, to their administrators, and nowhere else. See
[Importing the forms and results of Jahia Forms](forms-import.md).

### Who is affected

Nobody by default: the module is for the sites that collected submissions with Jahia Forms and move them to
Formidable. Once a migration is done, disable the module on the site, or uninstall it: the imported forms, fields
and results are the site's, Jahia keeps the content types a module declared after it is undeployed, and the Results
page keeps showing the imported entries as it shows any other.

One case needs a procedure: an instance that ran a **0.6.0 development build** in which the import still lived in
the engine. Its content types stay registered to the engine, and the module's definitions clash with them at
install — see [The module](../architecture/forms-import.md#the-module) for the steps. A released engine never
declared them.

## 0.5.x → 0.6.0: sensitive fields and the password input

**Nothing to migrate, nothing to configure.**

### What changes

0.6.0 adds a type-level marker, `fmdbmix:sensitiveField`, for a field whose value is a secret, and a first field type
that declares it, the **Input Password** of `formidable-extended-inputs` (`fmdbext:password`). The value of such a
field reaches only the code that opts in to it from Java: a contextual action of another module, such as a sign-up
or a sign-in action, and the field actions written for a password. It never reaches Save to JCR, the e-mail
notification and content actions, forward, the response enrichers and so the jExperience event, the other field
actions, nor a log line. See [Sensitive fields](../architecture/form-submission-flow.md#sensitive-fields).

### Who is affected

Nobody on upgrade: no existing field type is sensitive, so every existing form submits, stores, mails and forwards
exactly what it did. Existing form actions and field actions see no change: the opt-ins
(`ContextualFormAction#sensitiveFieldsConsumed`, `FieldAction#consumesSensitiveValues()`) default to receiving
nothing, and only matter on a form that holds a password.

On a form that holds a password, the value is not in the results, the e-mails or what a forward target receives,
by design. A form with a password and no action that consumes it accepts the submission and drops the value,
with nothing logged. The developer of a module that ships its own field type holding a secret declares the marker
([A field whose value is a secret](../extension/how-to-extend-views-and-elements-from-third-party-module.md#a-field-whose-value-is-a-secret)).

## 0.4.x → 0.5.0: the configuration moves to five files, one per theme

**Automatic on every installation — check the five files after the upgrade.**

### What changes

Until 0.5 the module read one PID, `org.jahia.modules.formidable`, which a 0.4 installation configured either
through the provisioning API (which wrote `karaf/etc/org.jahia.modules.formidable.cfg`) or through the Felix
console (ConfigAdmin alone, no file). From 0.5.0 the module ships five configuration files, one per theme —
`org.jahia.modules.formidable.captcha.cfg`, `….uploads.cfg`, `….choiceOptions.cfg`, `….formActions.cfg`,
`….fieldActions.cfg` — every setting in them, commented, at its default, with the setting names unchanged but
one: `uploadAllowedMimeTypes` becomes `uploadAllowedTypes`, which also takes extensions (`pdf`, `docx`).
Jahia copies each file to `karaf/etc/` at the first start and never overwrites the copy; from then on the
files are the one place the module is configured from: edit them, or use the provisioning API with the
theme's PID. The old PID is no longer read. See [Configuration files](configuration.md) for the themes and
their settings.

### Who is affected

- **Configured before 0.5**, through the file, the provisioning API or the Felix console: the settings held
  at a value other than the default are carried into their theme's file at the first start, whichever way
  they were made — the module reads the old configuration through ConfigAdmin as soon as a theme's file is
  in place, and writes what it finds (the log shows `Carried over from org.jahia.modules.formidable into the
  theme's file:` with the setting names; `Nothing of org.jahia.modules.formidable to carry over` for a theme
  whose settings were all at their default). The old file, when there is one, gets a first line saying it is
  no longer read; it is never deleted.
- **Provisioning scripts** that `editConfiguration` the old PID must name the theme's PID instead: a script
  still writing `org.jahia.modules.formidable` changes a configuration nothing reads. A script setting
  `uploadAllowedMimeTypes` must name `uploadAllowedTypes`; the carry-over reads the former name.
- **File fields**: a field whose **Accept** setting names a type the allowed list no longer holds stops accepting
  it, with a warning naming the field (it used to keep accepting it). An empty list now refuses every file (it
  used to let every file through): **an installation that emptied `uploadAllowedMimeTypes` to accept any file**
  keeps doing so, the upgrade carrying the empty list as `uploadAllowedTypes=*/*`; a list emptied after the
  upgrade refuses every file, and the engine logs `uploadAllowedTypes allows no file type` at start. A field
  whose **Accept** setting is empty was already limited to the list on the server; the visitor's file picker now
  offers that list too. Pages already rendered keep the former list until the site's cache is flushed. See
  [Allowed file types](configuration.md#allowed-file-types).
- **Never configured**: nothing to do.

Two lists — the options sources (`optionsSources`) and the forward targets (`forwardTargets`,
`devForwardTargets`) — are no longer settings of a theme's file: each entry is a file of its own next to it,
`org.jahia.modules.formidable.choiceOptions.source-<id>.cfg` and `….formActions.target-<id>.cfg`, an entry of
`devForwardTargets` becoming a file with `development=true`. The
lines found at the first start, in the old configuration or in a theme's file, become one file each; the log
lists the ids (`The forward target lines became one file each, …: [...]`) and the theme's file loses the settings
and gets the marker `formidable.linesConverted=true`. A **provisioning script** that sets one of these lists must
write one entry per id instead — `editConfiguration` with `org.jahia.modules.formidable.formActions.target-<id>`
and the entry's settings (`id`, `label`, `url`…) — see
[Configuration files](configuration.md#the-lists-one-file-per-entry): a list set on a theme's PID after the
conversion is not read.

**An id is now letters, digits, dashes and underscores only**, since it names the entry's file; earlier builds
accepted any non-blank id. To check: look in the lists for an id holding a dot, a space or another character —
the log also says it at the first start, `The … lines [...] of <PID> have an id that is not letters, digits,
dashes and underscores`. Such lines are not converted: they stay where they were (the theme's file, or
`org.jahia.modules.formidable`, which nothing reads any more), and the forms storing that id — a choice field's
source, a forward action's target — find nothing behind it. For each: declare the
entry as a file with a valid id, edit the forms that store the former id to pick the new one, then remove the
lines.

### How to check

Open the five files in `karaf/etc/` after the upgrade, and the entry files next to them. A setting that was not at its default before the
upgrade is in its theme's file, and the file carries the marker line
`formidable.migratedFrom=org.jahia.modules.formidable` the migration wrote. A setting its file shows at the
default was either at its default before (not copied) or lost to a write that kept failing — the log then says
`Gave up carrying the settings of org.jahia.modules.formidable over`, and the setting is to be re-entered.

### Deleting the old file

Nothing of 0.5 reads the PID `org.jahia.modules.formidable` for its settings. Two migrations read it: the carry-over
above, which runs once per theme and stamps the theme's file with `formidable.migratedFrom`, and the conversion of the
list lines, until the theme's file carries `formidable.linesConverted=true` (check 2 below). A theme whose file carries
its markers never reads the old configuration again, on a restart included. Once the checks below pass, delete
`karaf/etc/org.jahia.modules.formidable.cfg` — by hand, or with **Delete** in the OSGi Configurations Manager,
which removes the file and the PID together — and nothing changes for the module:

1. The five theme files carry `formidable.migratedFrom=org.jahia.modules.formidable`.
2. `org.jahia.modules.formidable.choiceOptions.cfg` and `….formActions.cfg` carry `formidable.linesConverted=true`,
   and the entry files are next to them, one per id of the former lists. A line whose id is not letters, digits,
   dashes and underscores was not converted (above): it is lost with the old file, so declare that entry as a file
   with a valid id, and point the forms at it, before deleting.
3. The log shows no `Gave up carrying … over`.

Deleting the file makes fileinstall drop the PID from ConfigAdmin, and nothing listens. Should a theme's file be
deleted later and recreated from the shipped defaults — so without the marker — the carry-over runs again for that
theme, finds no old configuration, carries nothing and writes the marker: nothing comes back. The OSGi
Configurations Manager lists properties, not comments, which is why it shows no `# Superseded on …` first line on
the old file; **Download** does.

## 0.4.x → 0.5.0: the mixin properties lose their `fmdb:` prefix, migrated at startup

**Who is affected**: every site with forms created or edited under 0.4.0 whose choice
fields take their options from the options-source mixins (`optionsMode`, `options`,
`optionsSourceKey`, `optionsRootCategory`, `optionsRootNode`, `optionsNodeType`), whose
select fields carry an empty-option label (`optionsEmptyLabel`), or whose date and datetime
fields carry bound modes (`minBoundMode`, `maxBoundMode`, `minRelativeAmount`,
`minRelativeUnit`, `maxRelativeAmount`, `maxRelativeUnit`). In 0.4.0 those thirteen
properties were named with an `fmdb:` prefix (`fmdb:options`, `fmdb:minBoundMode`,
`fmdb:optionsEmptyLabel`…) — the only prefixed properties of the model, where `fieldKey`,
`logics`, `msg*`, `min` and `max` never had one. Since 0.5.0 they bear the unprefixed
names above ([#310](https://github.com/Jahia/formidable/issues/310)).

**What happens at startup**: `MixinPropertyNamesMigration` rewrites every prefixed property
still present on a field under its unprefixed name — value and type kept, the translated
option list and empty-option label on each `j:translation_*` subnode — and removes the
prefixed one, in the default and live workspaces, through a system session Jahia does not
mistake for user-generated content. A field edited in the editor between an import and
the restart keeps its edited value: the prefixed one is dropped, never copied over a newer
value. It runs at engine activation and again on an elements redeploy, and is a no-op once
no prefixed property remains. The thirteen prefixed definitions stay in the CND for this
release, hidden, and the JCR-level `mandatory` of the four options-source settings
(`optionsSourceKey`, `optionsRootCategory`, `optionsRootNode`, `optionsNodeType`) and the four
relative offsets is lifted for this release (the editor still requires them) — both so that an
export taken from 0.4.0, whose fields carry only the prefixed names, is still accepted by the
import, and because Jahia refuses to deploy a module that adds a mandatory property to a
deployed type ("Major change in definition"), which would have blocked this very upgrade; **after importing such an export, restart the engine** (or
redeploy `formidable-elements`) so the migration renames what the import brought in —
until then those fields render without their options and bounds. The deprecated
definitions and the migration leave in 0.6, and the `mandatory` flags come back with them.

**How to check**: `jahia.log` reports
`[MixinPropertyNamesMigration] Renamed the prefixed mixin properties of N field(s) in workspace 'default'`
(then `'live'`). If the engine was upgraded before the elements, the engine start reports instead
`N field(s) … wait for the formidable-elements (re)deploy` — the field types still carry their 0.4.0
definitions — and the rename happens when the elements module is deployed. A field then reads back
under the new names:

```graphql
{
  jcr(workspace: LIVE) {
    nodeByPath(path: "/sites/<site>/contents/<form>/fields/<field>") {
      optionsMode: property(name: "optionsMode") { value }
      minBoundMode: property(name: "minBoundMode") { value }
      old: property(name: "fmdb:optionsMode") { value }   # null once migrated
    }
  }
}
```

**What to do in your own code**: a template set, a third-party module or an integration
that reads these properties — a view through `getNodeProps`, a GraphQL query, a JCR-SQL2
condition, a Content Editor override, a label key such as
`fmdbmix_dateBounds.fmdb_minBoundMode` or `fmdb_select.fmdb_optionsEmptyLabel` — must drop the
prefix (`minBoundMode`, `fmdbmix_dateBounds.minBoundMode`, `fmdb_select.optionsEmptyLabel`). The rendered markup and the submission payload do not
change.

## 0.3.0 (and earlier) → 0.4.0: formidable-elements must be reinstalled

**Manual procedure required** — this is the only step of the 0.4.0 upgrade
that is not automatic; see [Upgrade procedure](#upgrade-procedure) below.

### Symptom

Uploading formidable-elements 0.4.0 on an instance that already runs 0.3.0 (or
any earlier version) fails in **Administration > Server > Modules and
Extensions > Modules** with:

> Module upload failed because another module formidable-elements exists.

### Cause

PR [#139](https://github.com/Jahia/formidable/pull/139) changed the Maven
group id of formidable-elements from the JavaScript-module scaffolding
placeholder to the official Jahia namespace, so the module can be published on
the Jahia App Store (which also requires the `required-version` metadata added
in the same PR):

| | group id (`Jahia-GroupId` manifest header) |
|---|---|
| ≤ 0.3.0 | `org.example.javascript` (default generated by javascript-modules-engine) |
| ≥ 0.4.0 | `org.jahia.modules.javascript` (set via `jahia.maven.groupId` in `package.json`) |

Jahia identifies a module by the *group id + module id* pair. On upload,
`ModuleManagementFlowHandler` calls
`JahiaTemplateManagerService.differentModuleWithSameIdExists(id, groupId)` and
rejects the package when a module with the same id but a different group id is
already registered — the new package is treated as a *different* module
claiming an existing name, not as a new version.

formidable-engine is not affected: PR #139 only added a `jahia-depends`
property to its `pom.xml`, its Maven group id is unchanged.

### Upgrade procedure

1. Upgrade formidable-engine to 0.4.0 **first**. The element types
   (`fmdb:select`, `fmdb:radio`, `fmdb:checkbox`...) resolve the engine mixins
   they inherit from at the moment their own module registers: elements
   installed against an older engine keep that older view of the shared
   properties until they are reinstalled, so the engine must always carry the
   new definitions before the elements register against them. Since 0.4.0 the
   ordering is enforced: formidable-elements declares
   `Jahia-Depends: formidable-engine=0.4`, so it refuses to start until an
   engine at 0.4 or later is running (and formidable-extended-inputs requires
   both at 0.4).

   **Untick "Validate module definitions" for this upload too**: 0.4.0 removes
   three submission properties (ipAddress, userAgent, submitterUsername) that
   no version since 0.2.0 has written, so the validation rejects the upload as
   a major definition change (verified against a 0.3-era instance):

   > Module upload failed: Major change in definition :
   > [nodeTypeName=fmdb:formSubmission,type=MAJOR,
   > propDefDiffs=[[itemName=ipAddress,type=MAJOR,operation=REMOVED],...]],
   > cancel module deployment

   Expected here for the same reason as in step 3. Versions 0.2.0 and later
   never wrote these properties, but an instance that ran 0.1.x may still
   store values on old submissions: the upgrade leaves those values in place
   (0.2.0's changelog documents them as kept), they simply no longer have a
   definition — a content-integrity scan may flag them on such an instance.
2. In **Administration > Server > Modules and Extensions > Modules**, stop and
   uninstall formidable-elements 0.3.0 (or earlier). **Do not tick the option
   to delete the module content when uninstalling**: that choice erases every
   form and submission stored in the JCR. Left unticked, forms and their
   submissions are not affected; forms simply stop rendering while the module
   is absent.
3. Install formidable-elements 0.4.0 (then any extension module, such as
   formidable-extended-inputs, in the same movement). **Untick "Validate
   module definitions" before uploading**: the previous module's definitions
   are still registered in the JCR and 0.4.0 removes properties from them
   (they moved to engine mixins), so the validation rejects the upload as a
   major definition change:

   > Module upload failed: Major change in definition :
   > [nodeTypeName=fmdb:inputDatetimeLocal,type=MAJOR,...
   > propDefDiffs=[[itemName=min,type=MAJOR,operation=REMOVED],...]],
   > cancel module deployment

   This is expected here — the startup migrations take over for the existing
   content, so bypassing the check is safe for this upgrade.

   The engine log may also show `Could not migrate node ...` errors dating from
   step 1: the engine started while the element types still carried their old
   definitions. They are expected and recovered — the migrations that write
   through the element types (choice options, date bounds, list titles) re-run
   by themselves when formidable-elements is deployed; the translation fieldKey
   cleanup does not need to, its writes never involve those types. (The platform fires
   the same redeploy event when a module *stops*, so uninstalling the elements
   in step 2 re-runs the migrations too — some of that noise dates from step 2;
   the migrations are keyed on content state, so those runs are no-ops.)
4. **Verify formidable-elements is enabled on every site that uses it** (site
   settings, or **jContent > site > Modules**): uninstalling the old module in
   step 2 removed it from the sites' installed modules, and installing the new
   one does not put it back — until then the module's views are not served for
   those sites, and published forms render a "Module error" box instead.
   **0.4.0 repairs this automatically**: when formidable-elements deploys, the
   engine re-enables it on every site that holds forms but lost the module
   (`Re-enabled formidable-elements on site …` in the log) — once per site: a
   later deliberate deactivation is respected. This step is a verification, and
   the manual fallback if a site was missed — re-enabling by hand works
   immediately; a server restart does not.

   While you are there, check **formidable-engine** is enabled on the site too
   if its users need the **Form Results** panel: rendering and submissions work
   without it, the results panel does not. The engine's identity is unchanged
   by this upgrade, so a site that had it keeps it — this only concerns sites
   where it was never enabled.
5. **Reload jContent in every browser tab that was open during the upgrade**
   (a full page reload, not just closing the editor) before editing a form.
   The form editor's client code ships with the modules: a tab that kept the
   previous bundle shows fields with empty or missing settings — typically a
   conditional-logic rule whose value column is blank although the rule is
   stored — and nothing is wrong with the content.
6. Check that forms render again on the site.

This is a one-time migration: from 0.4.0 on, the group id is stable and later
versions install in place as usual — but the ordering rule of step 1 holds for
every upgrade that changes the engine definitions.

### If you installed in the wrong order (elements before engine)

Observed on a real replay: the elements module's definitions fail to parse while
the engine is still on 0.3 (`Error parsing definitions for DX OSGi bundle
formidable-elements` in the log), and the editor looks broken — wrong form
structure, Content Editor panels not applying. This **recovers on its own** the
moment engine 0.4 starts: the elements definitions are re-parsed against the new
engine mixins, and the content migrations run at engine activation (they are
keyed on content state, so nothing is lost or done twice).

Two things remain true whatever the order:

- **step 4 still applies** — the automatic re-enable runs when the elements
  module deploys, and the verification (plus the manual fallback) remains
  yours: a site missing the module renders broken forms and a broken editor
  even though the definitions and the migrated content are fine;
- if the editor still looks wrong after step 4, restart the formidable-elements
  bundle once (its definitions then re-register against the running engine).

### Leftover: the engine's former csrf-guard file

Up to 0.3 the engine shipped a csrf-guard file, `org.jahia.modules.jahiacsrfguard-formidable-engine.cfg`, that put
the submission endpoint under the token check (`urlPatterns`); 0.4 ships
`org.jahia.modules.jahiacsrfguard-formidable.cfg`, which whitelists it instead. The upgrade does not remove the old
file, so an instance that started on 0.2 or 0.3 keeps both in `karaf/etc/`. Harmless: the csrf-guard filter skips a
request any of its configurations whitelists, so the new file's whitelist wins — verified with an authenticated
submission on an upgraded instance. The old file is yours to remove; an instance installed on 0.4 or later has
nothing to find.

## 0.3.0 (and earlier) → 0.4.0: choice-field options are migrated at startup

**Nothing to do — the migration is fully automatic.**
`ChoiceOptionsContentMigration` runs at engine startup, in both workspaces,
moves the legacy values as-is and stamps the manual mode — published forms
keep rendering without a republish. The migration is keyed on content state
(a legacy property is present), so re-running it is a no-op. The migrated
fields do show up as *modified* (pending publication) in jContent afterwards;
see [the publication flag note](#migrated-content-shows-as-modified-in-jcontent).

0.3 allowed a language to translate the option VALUES themselves (`rouge`/`vert`
facing `red`/`green`); 0.4 shares one value set across languages, so such a
list converges the first time the field is saved: the language's values become
the default language's, and its labels **ride along by position** when the two
lists have the same size and no value in common — the shape of a translated
0.3 list. A language whose list genuinely differs (fewer rows, mixed values)
falls back to blank labels awaiting re-translation, and the editor shows the
raw value wherever a label is blank. Any conditional-logic rule that compared
one of these values follows the same realignment in that save, so it keeps
matching submissions.

These divergent-list behaviours are confined to migrated fields by a one-shot
marker the migration stamps and the first realignment clears: native 0.4
content — where a contributor may legitimately replace every option value in
one edit — is never label-paired or rule-remapped on the shape alone.

### What changes

PR [#193](https://github.com/Jahia/formidable/pull/193) unified the per-type
option properties (`options` on `fmdb:select`, `choices` on `fmdb:radio` /
`fmdb:checkbox`) into the single `fmdb:options` property (renamed `options` in 0.5.0, see
above) carried by the `fmdbmix:manualOptions` mixin, as part of the options-source feature.

### The one case needing attention: importing a 0.3-era export

A form export produced by 0.3.0 or earlier and imported into an instance
already running 0.4.0 re-creates the legacy storage *after* the startup
migration ran: the imported choice fields render empty option lists.

Restart the server (or the formidable-engine bundle) to re-run the migration,
or re-enter the options in the editor.

### Source-based option settings became mandatory — the manual list did not

0.4.0 marks the settings of the source-based option modes as mandatory: the
source key for a declared source, the root category for category options, the
root content and content type for content options. The manually typed option
list is deliberately NOT mandatory — the constraint actually moved the other
way: 0.3.0 declared the radio and checkbox `choices` list mandatory, and 0.4.0
lifts that, so a choice field can now be saved with an empty list (it renders
an empty field until options are entered). Migrated fields all carry their
options and satisfy the source-mode constraints as-is.

## 0.3.0 (and earlier) → 0.4.0: date bounds become bound modes, migrated at startup

**Nothing to do — the migration is fully automatic.**
`DateBoundsContentMigration` runs at engine startup, in both workspaces, and
stamps every field carrying a fixed bound with the `date` mode and its mixin —
the stored values stay in place, and published forms keep rendering without a
republish. The migration is keyed on content state (a fixed value without a
mode), so re-running it is a no-op. The migrated fields do show up as
*modified* (pending publication) in jContent afterwards; see
[the publication flag note](#migrated-content-shows-as-modified-in-jcontent).

### What changes

The fixed `min`/`max` properties of date and datetime-local fields moved from
the field types into the `fmdbmix:fixedMinDate`/`fmdbmix:fixedMaxDate` (and
datetime) dynamic-fieldset mixins, driven by the new `fmdb:minBoundMode` /
`fmdb:maxBoundMode` properties (renamed `minBoundMode` / `maxBoundMode` in 0.5.0, see
above; `none`, `date`, `today` — the day the visitor
submits the form — or `relative`, that day shifted by a signed offset). In the
editor each bound is now a dropdown, and the calendar (or the offset fields)
only appears for the choice that needs it.

Programmatic creation is affected, though: a script or integration (GraphQL,
JCR API) that used to write a plain `min`/`max` date property on these field
types now hits a constraint violation, because the property definition lives in
the fixed-bound mixin. Such writers must add the matching mixin
(`fmdbmix:fixedMinDate` and friends) and set the bound mode to `date` alongside
the value — exactly what the editor and the migration produce.

As with every upgrade that changes the engine definitions, install the new
formidable-engine before the new formidable-elements.

### The one case needing attention: importing a 0.3-era export

Like for the choice options above: a form export produced by 0.3.0 or earlier
and imported into an instance where the migration already ran keeps its fixed
bounds **enforced at validation time** (the submission pipeline reads the stored
values on the underlying node), but the rendered date pickers are unconstrained
and the editor shows the bound dropdowns as "none" until the migration runs
again. Restart the server (or the formidable-engine bundle) to re-run it.

## Migrated content shows as *modified* in jContent

Every startup migration below writes into **both** workspaces, so the live
site never waits for a publication — but the default-workspace nodes are
modified *after* their last publication, and jContent truthfully flags the
migrated fields and lists as *modified* (pending publication).

For the choice-options and date-bounds migrations both workspaces carry
identical migrated values (verified byte-for-byte): publishing the flagged
content changes nothing in live and only clears the flag. The list-titles
migration is the one exception — in live it only titles the languages already
published there, so publishing a flagged list ALSO pushes the default titles
of the not-yet-published languages; that is a real (if minor) change to live,
and publishing remains the contributor's decision.

## Startup migrations

The engine carries one-shot content migrations that run at every module start
(`@Activate`) **and re-run whenever formidable-elements is (re)deployed**
(`ElementsRedeployRetriggeredMigration`) — on the engine-first upgrade path the
engine-activation run fails against the previous element definitions, and the
elements-redeploy run is the one that does the work. They run on both
workspaces, keyed on the content state and idempotent.
They come in two waves. The 0.4.x wave exists for instances upgrading from 0.3.x
content. It **stays in 0.5.0** (decided 2026-09-10) so that a 0.3.x instance can upgrade
to 0.5.0 directly, without a stop at 0.4.0; it leaves in 0.6 together with the 0.5.0 wave
(`MixinPropertyNamesMigration` and `RedundantMixinMigration`, for 0.4.x content and the field actions of the 0.5.0 development builds) and
the deprecated definitions that wave reads. From 0.6 on, 0.5.x is the minimum upgrade source: every instance has then run
both waves at least once. The classes live in the engine's `migration` package, by wave — `v04` (0.3 → 0.4),
`v05` (0.4 → 0.5, the configuration's move to five files included), `common` for what both share —, and each carries
a `Lifecycle:` note in its Javadoc pointing here. Each also carries the `@RemovedIn("0.6")` marker, and so does every
read elsewhere that only keeps content not migrated yet working (a retired property name, a bound without a mode),
as an annotation in Java, a JSDoc tag in TypeScript and a comment in the CND (`// @RemovedIn 0.6`) on every
deprecated declaration: `grep -rn "@RemovedIn"` over the repository is the list of what 0.6 removes.

Every workspace pass goes through `MigrationSessions`. The **live pass runs with
JCR observation switched off**: Jahia records a direct live write on a published
node as user-generated content (`UGCListener` stamps `jmix:liveProperties` and
lists the properties in `j:liveProperties`), after which every publication skips
those properties for good — a migrated field would never take a later publication
into account (#281). A live pass that rewrote anything (or failed, since it may
already have saved some nodes) flushes the output caches itself, cluster-wide,
since the cache invalidation does not see the change either; the flush is
best-effort and never fails the migration. The Cypress specs exercising a
migration assert the invariant with `expectNoLiveOwnedProperty`, translation
subnodes included.

An instance upgraded from 0.3 with a **0.4.0 development build older than #282**
carries that marker on its migrated fields, and the migrations never revisit a
migrated node: clear `jmix:liveProperties` from them in live, or upgrade again
from a 0.3 restore. No released version is concerned.

| Class (`org.jahia.modules.formidable.engine.migration.v04` and `.v05`) | Introduced | Leaves in | What it rewrites |
|---|---|---|---|
| `ChoiceOptionsContentMigration` | 0.4.0 (#193) | 0.6 | Legacy `options`/`choices` of choice fields → `fmdb:options` (`options` since 0.5.0) + manual mode |
| `DateBoundsContentMigration` | 0.4.0 (#202) | 0.6 | Fixed date/datetime bounds without a bound mode → mode `date` + fixed-bound mixins |
| `TranslationFieldKeyCleanup` | 0.4.0 (#215) | 0.6 | Stray `fieldKey` on `j:translation_*` subnodes of form elements |
| `ListTitlesContentMigration` | 0.4.x (#231) | 0.6 | Missing `jcr:title` on a form's `fields`/`actions` lists → the type's default label, per site language (in live, published languages only) |
| `MixinPropertyNamesMigration` | 0.5.0 (#312) | 0.6 | The thirteen `fmdb:`-prefixed properties (options source, date bounds, the select's empty-option label) → unprefixed names, translations included; the deprecated definitions it reads leave with it |
| `RedundantMixinMigration` | 0.5.0 (#359, #361, #365) | 0.6 | A mixin still listed in `jcr:mixinTypes` by a node whose type has since taken it as a supertype — the `fmdbmix:advanced<Type>Settings` of text, textarea, number and range fields, the `fmdbmix:fieldActionFeedback` of field actions, saved before 0.5.0 — dropped, values kept; look for "[RedundantMixinMigration] Dropped the redundant" in the log |

A type registered by one module keeps the supertypes it resolved then, whatever another
module's CND declares afterwards (measured on 8.2.4: after the engine redeploy,
`fmdbsample:blockedWordsAction` reported `fmdbmix:fieldAction` but not its new supertype
`fmdbmix:fieldActionFeedback` until the samples module was redeployed). So on an instance that
already holds field actions — a 0.5.0 development build; 0.4.0 has none — **redeploy the
modules declaring field-action types after the engine**, or restart Jahia: until then
`RedundantMixinMigration` defers their actions (it re-runs on any module's redeploy) and a
new action of such a type shows no behaviour and message settings in the editor.

An instance that ran a **0.5.0 development build carrying the sensitive flag** (#369 to the flag's removal,
2026-10-05) refuses the next engine: Jahia's `DefinitionsBundleChecker` rates the property it no longer declares,
`profileSensitive` on `fmdbmix:profileMappableField`, a MAJOR change and cancels the deployment. Deploy the engine
once with `ignoreChecks` (provisioning `installOrUpgradeBundle` … `"ignoreChecks": true`), then redeploy
`formidable-elements` and `formidable-extended-inputs`: a field type keeps the supertypes it resolved until its
own module is redeployed (above). A field still holding the value then no longer exposes it, and saves, opens in the
editor and publishes normally (measured on 8.2.4). No released version is concerned: 0.4.0 has no jExperience
module. The flag's first home, `fmdbmix:jExperienceSensitiveField`, stays declared until 0.6 for the builds between
#326 and #369 that never ran the migration of #369.

Removal checklist: delete the class and its unit test, drop its Cypress spec in
`tests/cypress/e2e/migrations/` (listed in `tests/scenarios/migrations.md`), remove the row above, and resolve every
`@RemovedIn("0.6")` its Javadoc or its readers name. Once
`RedundantMixinMigration` is gone — every 0.5.x instance has run it, so no node lists one
of the retired mixins any more — those mixins **may** be inlined: the advanced settings
declared under `fmdb:inputText`, `fmdb:textarea`, `fmdb:inputNumber` and `fmdb:inputRange`
themselves, the feedback settings under `fmdbmix:fieldAction`, the mixin declarations and
their override files dropped, the labels re-keyed on the types. Optional and cosmetic
(decided 2026-10-02): the supertype form is final as it stands. What forbids it in 0.5 is
the nodes saved before, which still list the mixin until the migration runs; a type
declaring a property its node's mixin also declares has no effective node type for
Jackrabbit, so those nodes would refuse every write. If it is done, a 0.4 export imported
afterwards lists an unknown mixin on its text fields: say so in this note. When the last row
goes, delete the whole `migration` package and its tests — `common` (`ElementsRedeployRetriggeredMigration`,
`MigrationSessions`, `MigrationWrites`, `MigrationMarker`), `v04`, `v05` with `LegacyConfigurationMigration` and
`FormerListLines` —, the `migrations` Cypress folder, and the `RemovedIn` annotation once nothing carries it. The two marker mixins of the engine's CND
are a different matter: a declaration that disappears while nodes still carry it leaves
those nodes with an unknown mixin, and nothing flags it at deploy time — the definitions
check diffs only the types present in the new CND.

- `fmdbmix:migratedChoiceOptions` clears itself, but only at a save: `ManualOptionsLanguageSync` removes it the
  first time an editor saves the field and its languages realign. A 0.3 choice field nobody has saved since
  still carries it, and 0.6 drops what the marker gates — the positional pairing of its labels and the remap of
  its 0.3 logic rules (`FormLogicRuleValueRemap`). Read value-keyed, such a field loses the labels of the
  languages whose values translated the identity, and a 0.3 rule stored on an editing-language value (`rouge`)
  never matches again. **Open, to settle with 0.6:** either the administrator saves those fields before the
  upgrade — `SELECT * FROM [fmdbmix:migratedChoiceOptions]` lists them, in both workspaces — or 0.6 ships a
  last one-shot that realigns every marked field at startup, the save's work, before the gate goes. The
  declaration goes once no field carries it.
- `fmdbmix:elementsReactivated` is stamped once per site healed on a 0.3.x path and removed
  nowhere — that permanence is what makes the healing one-shot — so every such site still
  carries it in 0.6. Keep its (empty) declaration in the CND and delete only the code that
  stamps and reads it; or ship a one-shot that strips it from the sites first, and drop the
  declaration one version later.
