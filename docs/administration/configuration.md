# Configuration files

The engine is configured through five OSGi configuration files, one per theme, and the Forms import module
through one file of its own, read as it stands (below), all under
`digital-factory-data/karaf/etc/`. The module ships each file with every setting at its default and a
comment for each; Jahia copies a file there the first time the module starts without it, and never
overwrites the copy afterwards (its first line is the `# default configuration` marker the extender looks
for). Edit the files, or use the provisioning API (`editConfiguration` with the theme's PID); fileinstall
applies a change without a restart. Avoid the Felix Web Console for these PIDs: it rewrites the file in a
typed syntax (`L"5"`, quoted strings) a `.cfg` file does not read back.

## Settings added by a later version

Since your copy of a file is never overwritten, a setting a later version adds would not reach it. The module
therefore completes each file at every start: a setting the file does not hold is appended at the end, at its
default, and the log names them — `[org.jahia.modules.formidable.<theme>] Added the settings missing from the
theme's file, at their defaults: [...]`. Nothing else changes: a value present in the file, edited or not, stays
as it is, your comments stay, and a line the module does not know is left in place. A setting you delete from a
file comes back at its default at the next start, which is the value the module applied without it anyway. The
[upgrade notes](upgrade-notes.md#settings-added-to-the-configuration-files) list the settings each version adds.
A configuration made without a file (the Felix console) is not completed. The Forms import file is read as it
stands, never completed: it ships whole with the import, a module of its own (`formidable-forms-import`).

## The five themes, and the file of the Forms import

| Theme | PID and file (`karaf/etc/<PID>.cfg`) | Settings | Read by |
|---|---|---|---|
| CAPTCHA | `org.jahia.modules.formidable.captcha` | `captchaSiteKey`, `captchaSecretKey`, `captchaScriptUrl`, `captchaWidgetVar`, `captchaTokenField`, `captchaVerifyUrl`, `captchaHttpConnectTimeoutSeconds`, `captchaHttpRequestTimeoutSeconds` | the widget in the page, the verification at submission — [CAPTCHA server-side validation](captcha-server-side-validation.md) |
| Uploads | `org.jahia.modules.formidable.uploads` | `uploadMaxFileSizeBytes`, `uploadMaxRequestSizeBytes`, `uploadMaxFileCount`, `uploadMaxPartCount`, `uploadAllowedTypes`, `uploadsRequireQuarantine` | the multipart parser, the early size guard, the e-mail action's attachment bound, the file field and its `accept` choicelist — [Allowed file types](#allowed-file-types); the dispatch of the uploads to the actions — [A mandatory quarantine](#a-mandatory-quarantine) |
| Choice options | `org.jahia.modules.formidable.choiceOptions` | `optionsSourcesCacheTtlSeconds`, `optionsQueryMaxResults`; the sources, one file each (below) | the options sources a choice field may pick — [Choice field options sources](../architecture/choice-field-options-sources.md#declaring-sources-administrator) |
| Form actions | `org.jahia.modules.formidable.formActions` | `enableDevForwardTargets`, `forwardHttpConnectTimeoutSeconds`, `forwardHttpRequestTimeoutSeconds`; the forward targets, one file each (below) | the forward action and its target picker |
| Field actions | `org.jahia.modules.formidable.fieldActions` | `enableDevFieldActionEndpoints`, `fieldActionHttpConnectTimeoutSeconds`, `fieldActionHttpRequestTimeoutSeconds`, `fieldActionVerdictCacheTtlSeconds`, `fieldActionRateLimitPerMinute`, `fieldActionMaxValueLength`, `fieldActionMaxValuesPerField` | the calls of the field actions (and whether a development endpoint may be called) and the pre-check endpoint; the service a check calls is in its own module's configuration — [Field actions: services and limits](field-actions.md) |
| Forms import | `org.jahia.modules.formidable.formsImport` | `maxFileSizeMb` | the bound on the export the **Import** button of the Results page takes — [Importing the forms and results of Jahia Forms](forms-import.md). Shipped by `formidable-forms-import`, not by the engine: the file exists once that module is installed, and the button follows the module being enabled on the site, not a setting |

The setting names are the ones of the single file of earlier builds but one — `uploadAllowedMimeTypes` is now
`uploadAllowedTypes`, since it takes extensions too — except two of the lists, which are now one file per
entry (below). Any other line copied from an old file into its theme's
file is read as it was; the migration below reads the renamed setting under its former name, does not carry a
list still at the former default — the new default holds the same seventeen types, written as extensions — and
carries an empty list, which meant any file until 0.5, as `*/*`. The PIDs are dotted on purpose — `org.jahia.modules.formidable-captcha`
would declare an instance of a factory configuration, which none of these is — so the five files sort
together in `karaf/etc/` and in the Felix console.

Each file is logged when it is read (`CaptchaConfigService configured: …`, `UploadsConfigService configured: …`,
and so on), with what was accepted; a refused entry — a target without HTTPS, an entry without an id — is
logged with its id and the reason, never a credential. A zero or negative
timeout or bound is refused and the default applies, with a warning naming the setting.

## Upload limits

Four settings of `org.jahia.modules.formidable.uploads` bound a submission. They apply to every form and every
file field of the platform, and the server enforces them. The browser also checks the file size and the file count
of each field at selection, as [the limits of a file field](#upload-limits-of-a-file-field) state.

| Setting | Default | What it bounds | Refusal |
|---|---|---|---|
| `uploadMaxFileSizeBytes` | `10485760` (10 MB) | The size of one part of the request, a file or a text value. | HTTP 413, `FMDB-019` |
| `uploadMaxRequestSizeBytes` | `52428800` (50 MB) | The size of the whole request body. | HTTP 413, `FMDB-003` |
| `uploadMaxFileCount` | `10` | The number of files in the request, all file fields together. | HTTP 400, `FMDB-021` |
| `uploadMaxPartCount` | `1000` | The number of parts in the request: one per value of a field, one per file, declared or not. | HTTP 413, `FMDB-022` |

A form sends one part per value: one for a text field, one for each option checked in a choice field, one for
each file. The engine sets no limit on the fields of a form, so the default leaves room for a form of several
hundred fields, with choice fields of many options and the files of `uploadMaxFileCount`. Inside the request size,
a client can otherwise send hundreds of thousands of tiny parts, each one stored and validated. Raise the setting
for a form that sends more parts.

A value of zero or less is refused, and the default applies with a warning that names the setting. The start
log prints the size limits in bytes and the counts as numbers:
`UploadsConfigService configured: uploadMaxFileSizeBytes=10485760, uploadMaxRequestSizeBytes=52428800, uploadMaxFileCount=10, uploadMaxPartCount=1000, …`.

The server checks the limits in this order:

1. Before it reads the body, the server compares the `Content-Length` header with `uploadMaxRequestSizeBytes`. A
   request over the limit gets `FMDB-003`, even when no form has its identifier. A missing or malformed form
   identifier still gets `FMDB-002` first.
2. While it reads the body, the server counts the bytes again, so a chunked request with no `Content-Length` gets
   `FMDB-003` when it passes the limit.
3. The server counts every part at its header, before it reads it, whatever its field. The part after
   `uploadMaxPartCount` is refused with `FMDB-022`.
4. The server counts the files of the declared file fields as they arrive. A file is a file part with a name: a
   file field left empty sends a part with no name and no content, which does not count. The file after the
   limit is refused with `FMDB-021` before the server reads its content. A part with no name but with content
   counts too, at its first byte.
5. The server stops a part that passes `uploadMaxFileSizeBytes` while it reads it, with `FMDB-019`. A part can also
   declare its own size in a `Content-Length` header. The server then refuses it before it reads the part, even
   when the form does not declare its field.

The answer of each refusal names what the browser needs to explain it, in an `upload` object:
[Formidable Error Codes](error-codes.md). The server log has one warning per refusal. The warning names the limit,
and the field when the form declares it. It never names a file or a value.

### Upload limits of a file field

An editor can lower two limits on each file field, in the **Constraints** group of the **Field settings** section
of the field:

| Setting | Property | What it bounds | Empty |
|---|---|---|---|
| **Maximum file size (MB)** | `maxFileSizeMb` (double) | The size of one file of the field, in MB with decimals. One MB is 1,048,576 bytes, as in `uploadMaxFileSizeBytes`. | `uploadMaxFileSizeBytes` applies. |
| **Maximum number of files** | `maxFiles` (long) | The number of files of the field. It applies when **Multiple files** is on. A field whose **Multiple files** is off takes one file, whatever this value. | `uploadMaxFileCount` applies. |

A field limit can only lower a server limit:

- **On save**, when the editor sets or changes a limit, the editor refuses a size under one byte, a number of files
  under one, and a value above the server limit. The message names the current server limit, in MB or in files. The
  tooltip of each setting names the server setting, because the editor cannot show the current value there.
- **At each submission**, the server takes the lower of the field value and the server limit. A value saved before
  an administrator lowered the server limit is therefore lowered too, and the field keeps working. The editor can
  still save the other settings of the field: the save checks only a limit that it sets or changes. An import and a
  publication do not run the save check. A copy does: the pasted field sets its limits again, so the paste of a
  field whose limit is above the server limit is refused until an editor lowers that limit on the source field.

The engine computes these effective limits in one place (`FileFieldLimits`). The server checks them while it reads
the request, and the field's view gives them to the browser as `maxFileSizeBytes` and `maxFiles`, next to the
accepted types. A page already rendered keeps the limits it was rendered with until the site's cache is flushed,
and the server still checks each file against the current limits. With the default server limits, an empty field
takes files of up to 10 MB. It takes up to 10 files when **Multiple files** is on, and one file otherwise.

The order of the checks extends two steps of the list above:

- Step 4 also counts the files per field. Once the request is within `uploadMaxFileCount`, a field that carries more
  files than its effective limit gets `FMDB-020`, before the server reads the file after the limit. The request
  limit comes first: a field whose effective count is `uploadMaxFileCount` is never refused with `FMDB-020`.
- Step 5 stops a file at the effective limit of its field, with `FMDB-019`, and so does the refusal of a part that
  declares its size. The `maxBytes` of the answer is that limit. The server holds a file in memory, so it also
  stops a file at 2,147,483,638 bytes, about 2 GiB, whatever `uploadMaxFileSizeBytes` says.

What the visitor sees:

- **At selection**, the browser checks the type, the size of each file and the number of files of the field. It
  does not keep a file that breaks one of them, and keeps the other files. Under the field, one line names each
  problem: the refused extensions, each file too large with the limit in KB or MB in the number format of the
  page's language, or the number of files the field takes. The editor can replace the size line and the count line
  with the field's own messages, under **Validation messages**. When no file
  is left, the field shows its error, and the form cannot be sent until the visitor chooses other files. On a field
  that is not required, closing the file picker without a file lifts the error too.
- **When the server refuses**, the form shows a message of its own for each refusal: under the field for a file
  too large, too many files in the field or a type the field refuses, and above the form for the limits of the whole
  request. [What the visitor reads](../architecture/form-submission-flow.md#what-the-visitor-reads) lists them.
- **After a change of a server limit**, a page already rendered keeps the former limits in the browser until the
  site's cache is flushed, as it does for the allowed types. The server checks the new limits at once, and the
  visitor reads the server's message instead of the browser's.

## Allowed file types

`uploadAllowedTypes` lists the file types a file field may accept, comma-separated. Each entry is an
extension (`pdf`, `.docx`), a MIME type (`application/pdf`), a wildcard (`image/*`), or `*/*` for any file.
An extension stands for the MIME type Apache Tika gives it, and a MIME alias stands for its canonical type (`audio/x-wav` is
`audio/vnd.wave`, the type Tika detects a WAV file as): the engine resolves every entry once, when it reads the
file, and logs what it resolved (`uploadAllowedTypes: read as [pdf = application/pdf, …]`); an entry that is
neither a MIME type nor an extension Tika knows is ignored, with a warning. From then on everything compares MIME
types: `txt` allows `text/plain`.

The server accepts an uploaded file only when its content and its last extension both match the types of the
field. A refused file gets HTTP 400 and `FMDB-010`. A field whose types hold `*/*` skips the check, and its file is
stored with the type that Tika reads from the content and the name together. The check has these steps:

1. The name must end with an extension of one of the types, or with an extension whose type a wildcard of the
   field allows (`photo.png` on `image/*`). The extensions are Tika's list, the same list the browser receives,
   and the case does not count. Only the end of the name counts: `test.pdf.exe` fails on a PDF field, whatever
   its content.
2. Tika detects the type from the content alone, with no name as a hint. A name therefore never overrides a
   content that Tika knows.
3. A content with no known signature (Tika answers `application/octet-stream`) is refused: random bytes named
   `test.exe.pdf` fail on a PDF field. The one exception is an extension that names a type with neither a
   signature nor a family (below).
4. The content passes when its type is one of the types of the field, or the family of the type that the
   extension names (below).

The engine embeds `tika-core` alone, with no container detector. For a format built on a container, the engine
checks the **family** by content and takes the **kind** from the extension. The family is any type that Tika's
registry declares a parent of the kind, so the rule holds for every kind of the registry, not only the formats
below. The families of the default list:

| Family detected from the content | Kinds the extension can name |
|---|---|
| OOXML container (`application/x-tika-ooxml`) | `docx`, `xlsx` |
| Zip archive (`application/zip`) | `odt`, `ods`, and the OOXML kinds `docx`, `xlsx` |
| OLE2 compound file (`application/x-tika-msoffice`) | `doc`, `xls` |
| Matroska (`application/x-matroska`) | `mkv`, `webm` |
| QuickTime (`video/quicktime`) | `mp4` of the `isom` brand |
| Plain text (`text/plain`) | `csv`, and every other text type and XML type of the registry: Markdown, JSON, HTML, SVG… |

Plain text is the family of every text type, so on a field that lists `html` or `svg`, plain text named `.html`
or `.svg` passes and is stored with that type. List such a type only where a visitor may send it.

Any zip named `.docx` is therefore read as a Word document, and listing `docx` lets through any zip that a visitor
names `.docx`. Checking the kind by content would need Tika's container detectors (`tika-parsers`), a heavier
dependency the module does not take. The file is stored with the MIME type of the kind.

Plain text and CSV have no magic signature, but they are not accepted on their extension alone. Tika recognises
text by its bytes, so random bytes named `.txt` or `.csv` are refused. Only a type with no signature and no family
in Tika's registry falls back on its extension alone, with any content. No type of the default list is such a
type. An example is OneNote (`application/onenote`, `.onetmp`).

An extension shared by several types stands for one of them only — `ogg` is read as `audio/vorbis`, an Ogg video
is `ogv` (`video/ogg`). Give the MIME type when the extension is ambiguous. Tika's registry of the version the
module embeds says which type each extension stands for:
[tika-mimetypes.xml of Tika 3.3.2](https://github.com/apache/tika/blob/3.3.2/tika-core/src/main/resources/org/apache/tika/mime/tika-mimetypes.xml)
(search for `*.ogg`). The default list, `jpg,png,gif,webp,pdf,doc,docx,xls,xlsx,odt,ods,txt,csv,mp4,webm,ogv,mkv`,
holds no ambiguous extension.

For audio and video, Tika detects what is inside the container, which the file's name does not say: an Ogg video
is detected as `video/theora`, an Opus track as `audio/opus`. Tika's registry declares
these kinds of `video/ogg` and `audio/ogg`, so an audio or video file is also accepted when its detected type is a
kind of the type its name stands for, and that type is listed as such — `ogv` or `video/ogg`, not only
`video/*`. Otherwise the detected type must be the type of the field, or the family of the kind that the
extension names, never a kind of the type of the field: an XHTML page, detected by its content, is a kind of
`application/xml`, and listing `xml` must not let it through.

The list is the whole of what a file field may accept:

- a field whose **Accept** setting is empty accepts every listed type;
- a field whose **Accept** setting names types keeps those still listed — a type removed from the list is no
  longer offered to the visitor nor accepted by the server, and a warning names the field and the type each time
  the field is rendered afresh — not when the page is served from the cache —
  (`Field '<path>' accepts '<type>', which the uploads configuration does not allow: ignored`, or `which is not a
  file type` for a stored value that names none). Until the field is edited again, the content keeps the value and
  the field honours it again if the type is listed again; once a contributor saves the field in the Content
  Editor, the setting holds only the types still listed — the editor offers no other — and the removed type is
  gone for good;
- **removing a type therefore changes what fields accept, and can widen it.** A field that accepted only removed
  types accepts no file until it is edited, then — its **Accept** setting emptied by the save — every listed type,
  or any file under `*/*`. Replacing the list by `*/*` alone removes every specific type in that sense: a field
  restricted to PDFs keeps its restriction only if `pdf` stays listed next to `*/*`. Before removing a type, look for the file fields that name it (the warning above lists
  them as their pages render) and decide what each should accept instead;
- `*/*` accepts any file, whatever type Tika detects — it holds the types a future Tika adds, where a list of
  wildcards would not: a field without types then restricts nothing, in the visitor's picker nor on the server,
  and a field with types keeps its own. Any file includes HTML pages and SVG images: the results screens never
  open them as a page, but a file's own address opened in a browser displays it on the Jahia origin — list the types
  your forms need rather than `*/*` when you can;
- `image/*` accepts SVG images too, and an SVG image can carry a script, displayed on the Jahia origin in the same
  way. To accept photos, list `jpg`, `png`, `gif` and `webp` rather than `image/*`;
- an empty list accepts no file at all: every file field refuses every file, and the engine says so when it reads
  the file, giving `*/*` as the way to accept any file.

The server applies a change at once. Pages already rendered keep offering the former list — in the file picker, the
formats they list and their own check before sending — until the site's cache is flushed (jContent, or the
`flushSiteCache` GraphQL mutation): a type removed is then refused only when the form is sent, a type added is
refused by the page before anything is sent.

The **Accept** setting offers the listed types, each with the module's translated wording where the module ships
one (the seventeen default types, and the top-level wildcards: "Any image (image/*)"), else with a label made from
the type — its acronym or extension, then the extension: "ZIP (.zip)". `*/*` is never offered — a field without
types already accepts any file —: in its place the setting offers a wildcard for each top-level type of Tika's
registry (`application/*`, `audio/*`, `chemical/*`, `image/*`, `message/*`, `model/*`, `multipart/*`, `text/*`,
`video/*`, `x-conference/*` in Tika 3.3.2), beside the other listed types. Those wildcards narrow a field coarsely
only — `application/*` takes a PDF as well as an archive or an executable —: to let contributors restrict a field
to PDFs or to Word documents, list those types next to `*/*` (`*/*,pdf,docx`), and the setting offers them too. An administrator cannot give a type of their own a translated label; a developer adds
the key `fmdb_inputFile.accept.<mime/type>` to the module's resource bundle.

## A mandatory quarantine

A form can hold its uploads in quarantine until checks qualify them: the contributor turns on the option **Hold
uploads in quarantine** of the form ([The hold of the
uploads](../architecture/form-submission-flow.md#the-hold-of-the-uploads)). `uploadsRequireQuarantine` makes that
quarantine mandatory for every form of the platform.

| `uploadsRequireQuarantine` | A form with the option on | A form with the option off |
|---|---|---|
| `false`, the default | The form holds its files, and its actions after release receive them. | Every action receives the files. |
| `true` | The form holds its files, and its actions after release receive them. | No action receives the files. |

With `true`, a form with the option off still accepts a submission. The storage action stores the values with no
file, and an e-mail or a forward action sends the values with no file. The visitor is not told. The engine logs
one warning for each such submission that carries an upload, and the warning names the form.

The server applies a change at once. Set `true` only when a module that holds the uploads is deployed, and the
option is on for every form that takes a file.

A form with the option on needs a module that holds the uploads. Without one, the form refuses each submission
that carries a file, with [FMDB-018](error-codes.md). The form refuses it the same way in one other case.
The module `formidable-quarantine` is installed, but the site of the form does not have it, and no other hold
ranks below it. Enable the module on the site.

## The attachment limit of the e-mail action

The action **Email Form Content** attaches the uploaded files when its option **Attach uploaded files** is on. Its
setting **Max attachment size (MB)** limits the size of one attached file, and the default is 10 MB. The action
uses the lower of this setting and `uploadMaxFileSizeBytes`, so the setting cannot raise the server file limit.

The action leaves out a file over that limit, and still sends the e-mail with the other files:

- The body of the e-mail gets one line for each file that the action left out. The line names the file and says
  that the file was not attached because of its size. The line gives no link to the file.
- The line is in the language of the submission, in English, French, German or Spanish. Another language gets the
  English line.
- The engine logs one warning for each such file. The warning gives the field, the size of the file, the limit
  in bytes and the path of the action. The warning never gives the content of the file. It reads:
  `File of field '<field>' left out of the e-mail of <action path>: <size> bytes, over the attachment limit of <limit> bytes.`

A file that the action cannot attach, for another reason, is left out the same way. Its line in the body says that
the file could not be attached. Its warning reads
`File of field '<field>' left out of the e-mail of <action path>: it could not be attached (<error type>).`

Two files can have the same attachment name: two fields send `scan.pdf`, or two names differ only by accented
letters, which the attachment name replaces with `_`. The action attaches both. It numbers the second one before its
extension, `scan (2).pdf`, then `scan (3).pdf`, in the order of the files. Names that differ only by case count as
the same name.

## The files of the quarantine module

The module `formidable-quarantine` ships four configuration files of its own. The files exist once that module is
installed. Jahia copies each file to `karaf/etc/` the first time the module starts, and never overwrites your copy.
The module reads each file as it stands: a setting that the file does not contain takes its default.

| PID and file (`karaf/etc/<PID>.cfg`) | Settings |
|---|---|
| `org.jahia.modules.formidable.quarantine.run` | `periodSeconds`, `backoffInitialSeconds`, `backoffFactor`, `backoffCapSeconds`, `maxAttempts`, `lockLeaseSeconds`, `checkTimeoutSeconds`, `allowInProcessFirst` |
| `org.jahia.modules.formidable.quarantine.retention` | `retentionDays`, `periodSeconds` |
| `org.jahia.modules.formidable.quarantine.digest` | `serverUrl`, `maxEntries` |
| `org.jahia.modules.formidable.quarantine.files` | `fileAccess` |

[The configuration files](quarantine.md#the-configuration-files) of the quarantine page give the default and the
meaning of each setting.

## The lists: one file per entry

Two settings are lists an administrator adds to and removes from: the options sources a choice field may
take its options from, and the services a forward action may send a submission to. Each entry is a file of its
own, next to its theme's file:

| Entry | File (`karaf/etc/`) | Settings |
|---|---|---|
| Options source | `org.jahia.modules.formidable.choiceOptions.source-<id>.cfg` | `id`, `label`, `initializerKey`, `param` — [Choice field options sources](../architecture/choice-field-options-sources.md#declaring-sources-administrator) |
| Forward target | `org.jahia.modules.formidable.formActions.target-<id>.cfg` | `id`, `label`, `url`, `development` — [Form submission flow](../architecture/form-submission-flow.md#forwardaction--target-registry) |

The `id` setting is required: it is what the content stores (a choice field's source, a forward action's
target), so keep it once contributors use it. It is letters, digits, dashes and underscores
only — it names the file, and Jahia's configuration service finds a file by the start of its name, so `crm.eu`
would collide with `crm`: an entry with another id counts for nothing, with a warning. The `-<id>` of the file name is only
a convention for the reader — the `id` setting is what counts — and two files declaring the same id keep one,
with a warning naming the configuration kept and the one ignored. `label` is what the editor's picker shows, the
id when it is empty. Remove a file to remove the entry — except a file a module ships (below): Jahia copies it
back at the module's next start whenever it is missing, so empty its `id` instead, and the entry counts for
nothing. Whether Jahia leaves your copy alone is decided by the module's file, not yours: a shipped file that
carries a `# default configuration` line is copied only while missing, so your edits stay, the emptied `id`
included; a shipped file without that line is written back at every start of the module, and only the module
can retire it. A forward target:

```properties
# karaf/etc/org.jahia.modules.formidable.formActions.target-crm-prod.cfg
id=crm-prod
label=CRM (production)
url=https://crm.example.com/hook
```

A forward target marked `development=true` — a service over plain HTTP on `localhost` or
`host.docker.internal`, such as the samples module's `localhost` target — is honoured only while
`enableDevForwardTargets` is on (`false` by default; never in production), and a development id never shadows a
standard one.

Three ways to add an entry, all ending in the same file:

- **Write the file** in `karaf/etc/`; fileinstall loads it without a restart.
- **The provisioning API**: `editConfiguration` with the factory PID and the id —
  `org.jahia.modules.formidable.formActions.target-crm-prod` — writes that file.
- **The Felix console**: the factory's **+** button (*Formidable — Form actions — Forward target*, *Formidable —
  Choice options — Source*) opens a form of the entry's settings. The console keeps what it creates in its own storage, out of
  `karaf/etc/`; the module stores it again as a file through Jahia's configuration service, then deletes the
  console's copy — the log says `The forward target 'crm-prod' created in the console is now the file …`. The
  entry then shows in the console under a generated PID, the file carrying the id. Without an id nothing is
  stored and the log asks for one; an id already configured keeps its file, and the console's entry is left for
  you to delete.

A module may ship entries of its own, as the samples module ships the `country` source and the `localhost` target: a file under
`META-INF/configurations/`, copied to `karaf/etc/` the first time the module starts without it.

## Upgrading from the single file

Until 0.5 the engine read one PID, `org.jahia.modules.formidable`, whether from
`karaf/etc/org.jahia.modules.formidable.cfg` (written by the provisioning API, or by hand) or from ConfigAdmin
alone (the Felix console). Neither is read any more, and both are carried over at the first start of a
version with the themes:

1. Jahia copies the five theme files to `karaf/etc/` and fileinstall loads them, every setting at its default.
2. As soon as a theme's configuration comes from its file, the theme reads the old configuration through
   ConfigAdmin and copies every setting of the theme it holds at a value other than the default — as long as
   the theme's file still holds the default for it. A value already set in the new file wins, with a warning
   naming the setting. The values are written into the theme's file with a marker (`formidable.migratedFrom`);
   a theme with nothing to carry — a new installation, or an old configuration at its defaults for that theme —
   gets the marker too. The migration therefore runs once per theme, whatever it finds: an old configuration that
   appears later (a provisioning script still writing `org.jahia.modules.formidable`) is never read. The log shows
   `[org.jahia.modules.formidable.<theme>] Carried over from org.jahia.modules.formidable into the theme's file: [...]`,
   or `Nothing of org.jahia.modules.formidable to carry over`.
3. The old file, when there is one, gets a first line saying it is no longer read, whether or not anything was
   carried from it. It is never deleted — the administrator wrote it — and can be deleted once the five files
   are checked: nothing reads its PID any more, and deleting it brings nothing back (the checks are in
   [the upgrade notes](upgrade-notes.md#deleting-the-old-file)).
4. A write that fails (a persistence directory full or read-only) is tried three times in all, thirty seconds
   apart. Meanwhile the settings to carry stay in force — a CAPTCHA key or a forward target of the old file keeps
   working, the new file's defaults do not take over. After the third failure the theme's file rules as it stands
   and the log says `Gave up carrying the settings of org.jahia.modules.formidable over … re-enter the settings of
   this theme in it`. A restart starts the three attempts over.

**How to check**: open the five files after the upgrade. A setting that was not at its default before the
upgrade is there, in its theme's file, on a line without a comment; the marker line
`formidable.migratedFrom=org.jahia.modules.formidable` is the trace that the migration wrote the file. A
setting the old configuration held that its theme's file shows at the default was either at its default (then
it was not copied) or lost to a write that kept failing (then the log says so): re-enter it.

**The lists of earlier builds** — `optionsSources`, `forwardTargets` and `devForwardTargets`, one entry per
line (`id|Label|…`) — become one file per
line the first time their theme is read from its file, whether the lines sit in the theme's file (where the
step above carried them) or still in the old PID; the lines of `devForwardTargets` become entries with
`development=true`. An id an entry already declares — in its `id` setting, whatever its file is called — keeps
that entry, and its line is not carried. The settings are then
removed from the theme's file, which gets the marker `formidable.linesConverted=true`, and the log lists the
ids: `The forward target lines became one file each, karaf/etc/org.jahia.modules.formidable.formActions.target-<id>.cfg: [...]`.
A malformed line is logged and skipped. A line whose id holds anything but letters, digits, dashes and
underscores — a dot, a space, which earlier builds accepted — cannot become a file: the other lines are converted,
but the lines stay where they were found (the theme's file or `org.jahia.modules.formidable`), no marker is
written, and an error names the ids and that configuration at each change. The ids already converted are kept in
the theme's file (`formidable.linesConvertedIds`): a later run leaves them alone, so an entry you delete meanwhile
does not come back. Declare each such entry as a file
with a valid id, point the forms that store the former id at the new one — the choice fields' source, the
forward actions' target —, then remove the lines. A conversion that fails is tried again at the theme's next change. The
same happens on an instance that ran a 0.5 snapshot build, whose theme files still held the lists.

**In a cluster**, each node reads its own `karaf/etc`: the migration runs on every node at its first start, from
that node's old configuration. Keep the five files, the import module's, and the entry files, the same on every node, as for any file of `karaf/etc`.
