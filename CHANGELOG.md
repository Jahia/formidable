# formidable Changelog

## 1.0.0

### Breaking Changes

* Added conditional display to rich text and other form content, so it shows only when the visitor's answers match its rules; redeploy any module that declares its own form content types after upgrading, as the 0.6.x → 1.0.0 upgrade note explains (#460)

### New Features

* Added a way for form actions to tell visitors why a submission was refused, above the form and under the fields concerned

### Bug Fixes

* Fixed required checkbox groups failing accessibility checks; screen readers still announce them as required

## 0.6.0

### New Features

* Added a One-at-a-time form experience that shows one field or fieldset per screen, inside the form's steps. Visitors move on with Next, the Enter key, or one pick in a radio group, card, rating or scale, and fields hidden by conditional logic are skipped (#423)

* Added a Password field whose value reaches only the action that needs it, never results, e-mails or logs (#447)

* Added a visitor's jExperience profile property as a source of conditional logic (#422)

  A field can now be shown or hidden on a property of the visitor's profile, for example "Company size" only when `countryName` equals `FR`. While the tracker is blocked or the visitor gave no consent, the condition is false and the field stays hidden. The author picks the property from the profile properties of jExperience.

  A module of your own can now add a source of conditional logic too, through `@jahia/formidable-library/logic-sources`. A rule on a source whose module is not installed keeps its field hidden.

* Added a Phone field that shows the phone keypad on mobile devices and checks the format of the number (#459)

  The browser offers the visitor's saved number, and an author can replace the default format with a stricter one or turn the format check off.

* Added a warning in Page Builder when a form’s captcha is not set up, and a line naming a sign-in-only form (#416)

* Added a help text to fieldsets, shown under the legend and read with the group by assistive technology (#441)

* Added a Matrix view for fieldsets: radio or checkbox fields with the same options lay out as a grid (#439)

* Added a centred column to a form edited in the Page Builder from its content folder (#297). It shows with jContent 3.9.1 and default 8.11.0 or later, in the Page Builder only.

* Added the choice to attach imported Jahia Forms results to an existing form, with its field names mapped (#397)

* Improved the Jahia Forms import: a radios or checkboxes matrix becomes a grid of fields, one per row (#440)

* Changed the Jahia Forms import into an optional add-on: install Formidable Forms Import, enable it on the site (#414)

* Added the visitor profile mapping of imported Jahia Forms fields prefilled from a jCustomer property (#399, #403)

* Added a downloadable report of each Jahia Forms import: what each submission lost and what to redo by hand (#403)

* Improved the Jahia Forms import review: one row per form, plain to-do lists, and a choice not to import a form (#402)

* Added the import of Jahia Forms results from the Results page, with their forms recreated on request (#393, #396)

* The Jahia Forms import recreates a password field as a Password field, and an optional password or accept-terms box stays optional (#447)

* Added a Card field that shows the options of a single-choice question as clickable cards (#421)

  The Formidable library now gives developers the options of a choice field, so their own choice fields support every options mode.

* Added a Redirect action that sends visitors to a page or a web address after they submit a form (#152)

  Forms imported from Jahia Forms keep the redirect they had.

### Bug Fixes

* Added maven.jahia.com to the Maven repositories formidable uses to download its dependencies.

* Fixed forms in a multi-column layout so the columns beside them no longer drop below in Page Builder (#407)

* Fixed Page Builder drawing a captcha challenge: a Captcha line marks its place, shown in preview and live (#410)

* Fixed jContent crashing ("Something wrong happened") on a right click or in list mode once formidable was installed on a Jahia whose app-shell loads its shared libraries before the UI extensions: the editor extensions of formidable no longer ship Apollo Client in development mode, which froze the query results jContent sorts

* Fixed e-mail actions losing their message to one mistyped address: valid recipients get it, the typo is logged (#411)

* Fixed the field actions zone, which offered a button that did nothing on a site with no field-action type (#430)

* Fixed the fields and actions lists of a form, which a contributor could delete or cut by mistake (#418)

* Changed the Jahia Forms import to import nothing until you choose, with a menu that chooses for all forms at once (#437)

* Hid the Conditional display section from the create dialog of a field, the rules come once the field exists (#449)

## 0.5.0

### New Features

* Added the submitter's time zone to the form results and exports, shown with the other details of a submission (#302)

* Added a form actions zone to the Page Builder: see, order and add a form's actions from the page it sits on (#294)

* Changed the configuration files to be deployed with the module, ready to edit, with every setting at its default (#295)

  Each configuration file — one per theme, see the entry of #350 below — is copied to `karaf/etc/` at the first start with its settings commented at their defaults, and never overwritten; the files are the one place the module is configured from, by hand or through the provisioning API, and a change applies without a restart. An instance configured before 0.5, whichever way — the Felix console (ConfigAdmin alone, no file), the single file by hand, the provisioning API — has its settings carried into the theme files at that first start, as the entry of #350 describes; what could not be carried is logged (`Gave up carrying … over`) and is to be re-entered.

* Added a published package so a module of your own renders form fields like the built-in ones, masks included (#317)

  Add `@jahia/formidable-library` to your module (`yarn add @jahia/formidable-library`) to import the help block, the validation-message attributes and the input mask instead of copying their markup.

* Added automatic jExperience mapping rules: a published form with mapped fields feeds the visitor profile (#325)

  Map a field to a visitor profile property in the form editor and publish the form: jExperience gets the rule that writes each submission into the profile, updated at every publication and removed when the form is unpublished or deleted. Nothing to configure in jExperience.

* Added visitor profile updates on submission (#326)

* Added markers so your own module can offer a form type, or a field that submits one value per choice (#329)

  Carry the form marker on a content type of your own and the submission pipeline, the permissions sync and the results treat it as a form; carry the choice-cardinality marker on a field that draws one input per choice and it is read like the built-in checkbox. Neither marker needs a property, and the built-in types already carry them.

* Added the form content model's type names as constants your module imports, instead of copying each one (#329)

  A custom action, integrity check or integration now names a form type or a field marker through the published API rather than retyping the string, so a typo fails the build instead of silently matching nothing. See the extension guides for the classes to import.

* Added prefill of mapped fields from the visitor profile when the page opens, replacing the field's default (#336)

* Changed the buttons of a form to come with a style of their own instead of the browser's default (#338)

  Submit, reset, the multi-step pair, a Button field and the one offered after a submission are now drawn by the modules: a filled primary, an outlined secondary, a focus ring and a disabled state, every value set through a variable the styling guide documents. Sites that style their buttons from the site stylesheet are affected only if their rules target the button class alone: rules written under the form (`.fmdb-form .fmdb-btn`) still win, a bare `.fmdb-btn` ties and the last stylesheet loaded decides. To check, open a form and look at the buttons; if they no longer look like yours, either scope those rules under the form or set the `--fmdb-btn-*` variables instead of restyling. One thing to know either way: the message shown after a submission is rendered beside the form, so variables set on the form alone do not reach its button — set them on `:root`.

* Added a prefill that comes back when a visitor resets a form or starts another one (#338)

* Added a per-field choice of what follows a prefill: leave the field editable, make it read-only or hide it (#338)

* Added field actions: your own check of a field's value, run while the visitor types and again at submission (#344)

* Changed options sources and forward targets to one configuration file each (#352)

  **Breaking change for administrators.** These two lists are no longer lines of one setting (`id|Label|…`) in their theme's configuration file: each entry is a file of its own in `karaf/etc/`, named after its id — `org.jahia.modules.formidable.choiceOptions.source-<id>.cfg` and `org.jahia.modules.formidable.formActions.target-<id>.cfg` — and a development target is an entry marked `development=true`. An entry can also be added from the Felix console, and a module can ship entries of its own. **Who is affected:** installations that declared options sources or forward targets. **What happens at the first start:** the existing lines become one file each, and the log lists their ids (`… lines became one file each`). An id is now letters, digits, dashes and underscores only: a line whose id holds a dot or a space is not converted, and the forms storing that id must be pointed at an entry declared under a valid id. **What to do:** check the new files in `karaf/etc/`; change provisioning scripts to write one entry per id (`editConfiguration` with the file's name without `.cfg`) instead of the list settings, which are no longer read. Details in the administration guide, "Configuration files".

* Improved the text, email and textarea field editors: Content keeps the essentials, the rest is in Field settings (#359)
  The Advanced settings switch is gone, its settings sit in those groups; four HTML attributes without effect in a form are no longer offered.

* Improved the number, slider and date field editors: Content keeps the essentials, the rest is in Field settings (#361)
  The slider keeps its minimum and maximum in Content; the date bounds and their settings sit together under Constraints.

* Improved the choice, file and colour field editors: Content keeps the essentials, the rest is in Field settings (#362)
  The options of a choice field and the accepted types of a file field stay in Content: they define the field.

* Improved the consent, rating, scale and switch editors: Content keeps the essentials, the rest in Field settings (#363)
  The consent keeps its statement and terms page in Content, the rating and the scale the bounds that draw them.

* Added the removal of a form's entry from the Results page when all its results are deleted (#364). The entry of a form that was unpublished or deleted is flagged as such and can be removed the same way.

* Added arrow keys to the Results page: up and down along the forms, right and left between forms and submissions (#373).

* Added the settings a new version brings to your configuration files at startup, with their defaults (#374)

* Changed the engine's configuration from one file to five, one per theme (#350)

  **Breaking change for administrators.** The single file `karaf/etc/org.jahia.modules.formidable.cfg` (PID `org.jahia.modules.formidable`) is no longer read. Each theme now has its own file, `karaf/etc/org.jahia.modules.formidable.<theme>.cfg`, with `<theme>` one of `captcha`, `uploads`, `choiceOptions`, `formActions`, `fieldActions`; the setting names are unchanged. **Who is affected:** every installation that changed a setting — CAPTCHA keys, upload limits, options sources, forward targets, field action providers — through the file, the provisioning API or the Felix console. **What happens at the first start:** the module copies the five files with their defaults, then carries every setting held at a non-default value in the old configuration into its theme's file (the log line `Carried over from org.jahia.modules.formidable into the theme's file` names them); the old file gets a first line saying it is no longer read, and is never deleted. **What to do:** open the five files after the upgrade and check your settings are there; re-enter any the log reports as not carried over (`Gave up carrying …`); point your provisioning scripts (`editConfiguration`) at the theme's PID. Details in the administration guide, "Configuration files".

* Improved file fields: allowed types can be given as extensions, and fields offer only the types still allowed (#351)

  Every allowed type, even one an administrator adds, shows its extensions and a clear name. An empty list of allowed types now refuses every file instead of accepting any, and `*/*` accepts any file; an installation whose list was empty keeps accepting any file after the upgrade. A type removed from the list is no longer accepted by the fields that named it. The setting `uploadAllowedMimeTypes` is renamed `uploadAllowedTypes`; its value is carried over at the upgrade, but provisioning scripts must use the new name.

* Added a visible line for hidden fields in Page Builder, so you can select and edit them (#382)

* Changed the thirteen prefixed properties of choice and date fields to unprefixed names, migrated at startup (#312)

  **Breaking change** for code that reads those properties by name. In 0.4.0 the options of a
  choice field, the empty-option label of a select and the bound modes of a date or datetime field
  were stored under `fmdb:`-prefixed names — `fmdb:options`, `fmdb:optionsMode`,
  `fmdb:optionsSourceKey`, `fmdb:optionsRootCategory`, `fmdb:optionsRootNode`, `fmdb:optionsNodeType`,
  `fmdb:optionsEmptyLabel`, `fmdb:minBoundMode`, `fmdb:maxBoundMode`, `fmdb:minRelativeAmount`,
  `fmdb:minRelativeUnit`, `fmdb:maxRelativeAmount`, `fmdb:maxRelativeUnit` — the only prefixed
  properties of the model. They are now `options`, `optionsMode`, `minBoundMode`… like every other
  property.

  * **Who is affected**: a template set, a third-party module or an integration reading these
    properties in a view, a GraphQL query, a JCR-SQL2 condition, a Content Editor override or a
    label key (`fmdbmix_dateBounds.fmdb_minBoundMode` becomes `fmdbmix_dateBounds.minBoundMode`,
    `fmdb_select.fmdb_optionsEmptyLabel` becomes `fmdb_select.optionsEmptyLabel`).
    Contributors and visitors see no difference: the editor, the rendered forms and the
    submissions are unchanged.
  * **Existing content**: renamed automatically when the engine starts (both workspaces,
    translations included), nothing to do. An export taken from 0.4.0 still imports; restart the
    engine afterwards so the imported fields are renamed too.
  * **How to check**: `jahia.log` reports how many fields were renamed at startup (`Renamed the
    prefixed mixin properties of N field(s)`), and a field reads back under the new names in GraphQL.

### Bug Fixes

* Fixed the success message so a slow submission no longer waits an extra half second before showing it (#332)

* Fixed an unanswered form field writing an empty value into the visitor profile, blocking every later answer (#340)

* Fixed the Results page, which showed an error instead of the list when a form's reference could not be resolved (#366).

* Changed the Results page to mark a deleted or unpublished form with a coloured icon instead of a tag in the list (#367).

* Fixed the save of a field action by a translator, which failed on the behaviour and message settings (#368).

* Improved the form editor: the steps bar switch joins Buttons, the children block is hidden, one note on messages (#371).
  Under Validation messages, one sentence says that an empty message keeps the browser's, instead of a line under each message.
  The Logic section is renamed Conditional display, since its rules only show or hide a field.
  The rules of Conditional display sit right under the section title, with one sentence on what they do.
  On an email field, the Multiple emails switch sits in Content next to Required, as on a select or a file field.
  The settings of a field action sit right under Configuration, without a fieldset title.
  On the Results page, a form that lost its publication reads "Form unpublished" and a removed one "Form deleted"; deleting all results says once that the form leaves the list.

* Improved the rules editor of Conditional display, which reads a field's sources once instead of twice per rule (#372).
  Opening a field with rules, or adding a rule, no longer waits on two queries in sequence for every rule row.

* Fixed misleading migration errors in the server log during a direct upgrade from version 0.3 (#390)

* Improved the documentation: one folder per reader — styling, extension, administration, architecture (#307)

* Changed the Field actions switch of a field's editor: it now closes the Field settings section (#377)

* Fixed the file field still listing the uploaded file after a reset or when the visitor starts another submission (#290)

* Fixed the visitor profile integration so it installs next to jExperience 3.4+ and jCustomer 2.x as well as 4.x (#343)

* Fixed date and time answers showing as raw values in the form results (#285)

* Improved the styling guide: every class hook and variable documented, with a map of the rendered form (#303)

## 0.4.0

### New Features

* Added a ready-made title to every new form action (#169)

* Added a New content button to every step and field group in the Page Builder, so an empty one can be filled (#230)

* Improved form authoring with colour-coded zones and icons telling steps, fields and contents apart (#230)

* Added a translatable title to the field and action lists of a form, shown in the Page Builder (#231)

* Added live input-mask guidance while typing in text fields (#166)

* Added contributor-authored rich text help under form field labels (#142)

* Improved the select option rows with clearer placeholders and hover hints (#168)

* Changed source-based option settings to be required: a choice field must name the source its options mode needs (#196)

  **Breaking change.** You are affected if you create or import forms programmatically with a source-based options mode: the field can no longer be saved without the settings that mode needs — the source for a declared source, the root category for category options, the root node and content type for content options. The list of manually typed options is NOT required. In the editor nothing changes beyond the standard required indicators; existing forms are not modified, but the next edit of an incomplete field asks for the missing values.

* Added choice-field options filled live from admin-declared sources or categories (#193)

* Changed choice-field option storage to one shared format; existing forms are converted automatically at startup (#193)

  **Breaking change.** You are affected if you built custom views, queries or integrations that read a choice field's option list directly from its stored properties: selects, radios and checkboxes previously each stored their options under their own property, and they now all share a single one. Regular forms need no action: the conversion runs once when the new version starts, in both edit and live, and published forms keep rendering without a republish.

  One case needs attention: a form export made with version 0.3.0 or earlier and imported into an instance already running this version shows empty option lists on its choice fields until the server restarts, which re-runs the conversion. Restart after such an import, or re-save the options in the editor.

* Improved the form preview in jContent: every step and conditional field is shown, instead of a frozen first step (#233)

* Added choice-field options filled live from the site contents under a picked root (#196)

  The submitted value is the content path relative to the picked root, and the list is capped by a configurable limit: above it the field reports an error instead of silently truncating the options. Note that publishing the form also publishes the picked root and the contents under it; mark drafts as work in progress to keep them out.

* Added support for array entries in datalayer visibility rules (for example dataLayer.0.event) (#193)

* Added browser variables (such as datalayer entries) as conditional logic sources (#172)

* Added date and datetime bounds that follow the submission day, e.g. no birth date in the future (#202)

  **Upgrade impact.** You are affected if your forms use minimum or maximum dates: each bound is now a choice between a fixed date and the current date, and existing fixed bounds are converted automatically when the new version starts, in both edit and live — published forms keep rendering without a republish. Follow the documented installation order (see the upgrade notes), as for every upgrade that changes content definitions.

  One case needs attention: a form export made with version 0.3.0 or earlier and imported into an instance already running this version keeps its date bounds enforced when the form is submitted, but the date pickers and the editor do not show them until the server restarts, which re-runs the conversion. Restart after such an import, or re-select the bounds in the editor.

* Added date bounds at an offset from the submission day, e.g. age limits or booking windows (#210)

* Added the German and Spanish translations of every form element and form action label (#251)

* Added optional rating, scale, switch and consent fields, logic-ready and validated server-side (#172)

* Added numeric and boolean logic operators, with rules that survive renames, copies and imports (#172)

* Changed the editing of multi-step forms: every step is shown at once while authoring, with no step navigation (#230)

* Added a number field with spinner, minimum/maximum/step constraints and range validation messages (#175)

* Added a slider field with range bounds, end labels and tick marks, counted as answered on interaction (#176)

* Hardened form submissions by rejecting values for fields proven hidden by their display conditions (#183)

* Added URL parameters and cookies as conditions for showing or hiding a form field (#182)

* Added a style hook on fields driven by conditional logic, so template sets can flag them, notably in edit mode (#227)

* Added text, textarea and email fields as conditional logic sources (filled, empty, equals, contains) (#174)

* Added conditional logic date criteria that compare against the submission day instead of a fixed date (#205)

* Changed the form rendering module's identity; upgrading from 0.3.0 or earlier requires a one-time reinstall (#187)

  **Breaking change.** You are affected if any version up to 0.3.0 of the form rendering module is installed: uploading the new version fails with "Module upload failed because another module formidable-elements exists."

  Earlier versions were packaged under a placeholder group id; the module is now published under the official Jahia group id, as required for distribution on the Jahia App Store. Jahia treats a module with the same name but a different group id as a different module and blocks the upload.

  To upgrade, in **Administration > Server > Modules and Extensions > Modules**:

  1. Upgrade formidable-engine to the new version **first**, **with "Validate module definitions" unticked**: the new version removes submission properties no version since 0.2.0 has written, so the validation rejects the upload as a major definition change. This is expected — values stored by a 0.1.x instance are left in place.
  2. Stop and uninstall the old formidable-elements. **Do not tick the option to delete the module content when uninstalling** — that choice erases every form and every submission stored in the repository. Left unticked, forms and submissions are fully preserved; forms simply stop rendering while the module is absent.
  3. Install the new formidable-elements, **with "Validate module definitions" unticked**: the new version reorganizes some field properties, so the validation rejects the upload as a major definition change. This is expected — the automatic content migrations take over for the existing content.
  4. **Re-enable formidable-elements on every site that uses it**: the uninstall removed it from the sites' enabled modules, and forms show a "Module error" box until it is enabled again. A server restart does not repair this; re-enabling the module does, immediately.
  5. Check that forms render again. Existing content is migrated automatically; the migrated fields may show as *modified* (pending publication) afterwards — nothing is actually pending, publishing them is optional and only clears the flag.

  This is a one-time procedure: later upgrades install in place as usual. The full walkthrough, with the exact messages to expect, is in [docs/administration/upgrade-notes.md](https://github.com/Jahia/formidable/blob/main/docs/administration/upgrade-notes.md).

* Added a maintenance message on forms that store submissions while the platform is in read-only mode (#198)

  The message is editable per form and per language in the Response Messages tab, pre-filled with a translated default.

* Added translated default success and error messages, prefilled on newly created forms (#198)

* Added a configurable empty option label on select fields, so they start empty instead of preselecting a value (#196)

  Single-choice selects only: the option is not rendered on multiple selects. Starting empty makes the required validation of the field effective in the browser.

### Bug Fixes

* Changed failed submissions to answer with the status the failing action reported instead of a generic one (#271)

* Hardened submissions: a form declaring no field no longer stores arbitrary posted values (#242)

* Improved memory use when sending large form attachments by email (#249)

* Fixed form submissions being rejected for logged-in visitors by the Jahia CSRF protection (#200)

  Affects platforms running jahia-csrf-guard 4.3 and later: authenticated visitors received an error on every form submission, while anonymous visitors were unaffected. Cross-site submissions remain rejected by the built-in origin check.

* Improved the upgrade: sites that lost the form rendering module get it re-enabled automatically (#274)

* Fixed the CAPTCHA checkbox sometimes not appearing when the provider script takes time to load (#191)

* Hardened the automatic conversion of choice options so one broken field no longer blocks the others (#208)

* Fixed conditions on an enclosing section being skipped when a field shares its section's name (#268)

* Fixed submissions failing with a server error when a field shares its name with the section holding it (#262)

* Fixed the contributor guide's outdated description of how form field types are structured (#209)

* Fixed the security guide overstating the protections applied to submissions from logged-in visitors (#269)

* Changed the custom CSS field of a form to advise styling from the site instead, and fixed two wrong hints (#217)

* Secured the results CSV export against spreadsheet formula injection from submitted values (#241)

* Fixed custom form styles being dropped when a rule used quotes, '>' or an attribute selector (#265)

* Improved diagnostics: a condition whose source field was deleted is now reported in the server logs (#274)

* Fixed the upgrade guide and developer documentation drifting from the released behavior (#270)

* Fixed a display glitch when a form intro or message contains rich text (#247)

* Removed the unused submission metadata definitions (IP address, user agent, username); old stored values are kept (#244)

* Fixed a newly created fieldset offering no way to add fields from the Page Builder (#236)

* Improved failed submissions: the form now stays on screen with its values so visitors can simply retry (#263)

* Fixed form elements leaving a stray identity value on each translation, which made content-integrity scans fail (#215)

* Improved the content list offered inside a form: fields are grouped together, apart from steps and blocks (#216)

* Fixed the Page Builder create buttons of a form, which showed technical names for field, content and step types (#227)

* Fixed removing a form from a page: deleting now removes the reference, and Go to source opens the form (#234)

* Fixed conditions and labels being altered on native fields that reuse the migration's value-realignment path (#279)

* Fixed submissions being rejected after a section was hidden while a field inside it had its condition met (#263)

* Fixed forms refusing to send while a required choice field was hidden by conditional logic (#275)

* Removed a misleading unused dependency declaration from the form modules' build files (#272)

* Fixed fields hidden by a visibility rule staying editable: rules no longer apply while a form is being edited (#218)

* Improved the conditional logic editor: aligned fields, searchable selectors, errors shown on the faulty rule (#193)

* Changed rule saving so a visibility rule whose target was never chosen is removed instead of hiding the field (#193)

  Rules whose reference is filled but invalid are kept and shown in error in the editor.

* Changed the maintenance message to replace the form: nothing can be retried while the platform is read-only (#268)

* Fixed choice option values diverging between languages: every language now shares the default language's set (#211)

  Options are authored in the site's default language; every other language receives that list and translates only the labels. The options list is no longer required, so visiting another language never blocks saving a form field.

* Fixed dates shown one day early in confirmation messages for visitors in timezones west of UTC (#265)

* Fixed numeric-looking answers such as postal codes being reformatted in confirmation messages (#265)

* Fixed a field upgraded from an earlier version ignoring every later publication on the live site (#282)

* Fixed an upgrade issue where option lists translated before the upgrade lost their labels in other languages (#261)

* Fixed choice options and date bounds of 0.3-era forms staying unmigrated after the upgrade (#240)

* Fixed multi-step forms briefly showing the wrong buttons before the page finished loading (#263)

* Fixed conditional logic ignoring all but the innermost condition when sections with conditions are nested (#262)

* Changed the Page Builder boxes: field groups share one colour, the field list keeps the default look (#235)

* Hardened submissions: uploads are only accepted on file fields, and only forms accept submissions (#243)

* Fixed a harmless error logged at startup during an upgrade before all form modules were updated (#261)

* Fixed slider values losing their localized formatting in confirmation messages (#268)

* Fixed the upgrade guide to cover the definition warning shown when updating from older versions (#259)

* Improved the automatic module re-enabling to run once per site, so deliberately disabling it afterwards sticks (#276)

* Fixed access to form results: granting or revoking the reader role now takes effect after publication (#185)

* Fixed two simultaneous first submissions splitting a form's results in two (#246)

* Improved the results screen and exports: submission values follow the order of the fields in the form (#224)

* Improved the reliability of the built-in results reader role titles (#248)

* Fixed conditions showing an empty value in languages whose migrated option lists still diverge (#277)

* Fixed conditions written before the upgrade never matching again once their option values were unified (#278)

* Fixed accented characters showing as garbled text in the sample options source labels (#211)

* Improved help texts and validation messages so they behave consistently across all field types (#178)

* Fixed snapshot builds presenting themselves as the final release, which blocked installing the actual release (#260)

* Improved the custom options-source guidance: a static localized list replaces the repository-reading example (#203)

* Fixed hiding the steps indicator also disabling step-by-step display and validation (#263)

* Fixed step titles disappearing everywhere when the steps navigation option is turned off (#268)

* Fixed translated option labels being lost when a migrated choice field was first saved after the upgrade (#278)

* Secured file type detection by upgrading an embedded third-party library flagged by vulnerability scanners (#260)

* Improved the upgrade guide with the recovery path for modules installed in the wrong order (#273)

## 0.3.0

### New Features

* Added automated integrity checks and regression tests to detect corrupted Formidable form content and submissions.

* Changed form validation to show inline error messages instead of native browser tooltips (#115).

### Bug Fixes

* Conditional logic source resolution around sourceNodeId (#124)

## 0.2.0

### Breaking Changes

* Implement weakref model for conditional logic field resolution (#73)

* Clarified form type ownership and updated server-side semantics for containers, CAPTCHA, and authentication. (#86)

* Conditional step visibility in multi-step forms (#62)

* Conditional required field verification based on conditional rule (#62)

### New Features

* Hardened form CAPTCHA handling by validating verification endpoints and moving CAPTCHA tokens from URL parameters to secure request headers.

* Changed the public Java package for custom form actions to `org.jahia.modules.formidable.engine.api`. If you have custom form action implementations that import from the previous package, update your imports to use the new package and recompile your module.

* Add results permissions and delete action (#76)

### Bug Fixes

* Fixed form submissions so authentication and CAPTCHA can't be bypassed during repository errors (#79)

* Updated documentation based on review feedback.

* Improved form submission error handling and documented operational limits.

* Removed User and IP Address columns from the Form Results submissions view.

* Hardened form submission against cross-origin requests by requiring same-origin Origin/Referer checks (#82)
  Fixed uploaded file MIME detection so declared filenames no longer influence allowed-type checks (#82)

* Removed `ipAddress`, `submitterUsername`, and `userAgent` from newly stored form submissions; existing submissions keep these legacy properties but new CSV and JSON exports no longer include them.
  Hardened forwarded form submissions by sanitizing multipart field names to prevent header injection.
  Changed form submissions to be rejected with `FMDB-012` when the configured action list cannot be read, and with `FMDB-500` when form field metadata cannot be collected, instead of silently continuing.

* Improved form submission validation and updated email/forward actions to use shared utilities (#87)

* Package.json dependencies and versions (#99)

* Added sample extension modules and made conditional-logic rendering consistent across form containers.

* Review 2.1245 (#84)

* Improved reliability of escaping, validation, and configuration handling by expanding Java unit tests. (#92)

* Tighten outbound action safety checks (#80)

## 0.1.0

### New Features

* Initial Formidable alpha foundation for Jahia 8.2+
* Form rendering based on Jahia JavaScript modules
* Editor extensions powered by Module Federation
* First custom selector UI: SelectOptions
* Additional editor-side support for conditional logic
* Server-side submission pipeline
* Built-in actions (Save to JCR, Send email notification, Send submitted content by email, Forward submission to an external endpoint)
* Built-in protections (CAPTCHA support, optional authenticated-user-only submission guard)
* First Form Results administration UI in jContent for stored submissions
