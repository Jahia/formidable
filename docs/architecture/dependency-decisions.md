# Dependency Decisions

This project uses two distinct dependency strategies in its Java modules:

- `provided` for APIs and platform libraries that are expected to be supplied by Jahia at runtime
- embedded compile-scope libraries only when the module must carry its own isolated implementation

## `formidable-engine`

### Embedded libraries

- `org.apache.tika:tika-core`
  - embedded intentionally in the OSGi bundle
  - used for MIME detection during file upload validation — deliberately filename-aware (content plus declared filename), as the pom comment documents
  - its registry is also the module's one table of file types: an allowed extension's MIME type, a type's extensions and default label; the shipped `uploads.cfg` links the registry of this version, and a unit test fails when the link and the embedded version part
  - kept isolated from Jahia's platform-provided Tika line through OSGi bundle class loading

### Provided libraries

- `org.jahia.server:jahia-impl`
  - declared with global transitive exclusions
  - used only as the anchor API dependency for Jahia server types
- `javax.jcr:jcr`
- `javax.servlet:javax.servlet-api`
- `org.slf4j:slf4j-api`
- `org.osgi:osgi.cmpn`
- `org.osgi:osgi.annotation`
- `org.json:json`
- `com.sun.mail:javax.mail`
- `javax.activation:activation`
- `org.springframework:spring-context-support`
- `commons-lang:commons-lang`
- `commons-fileupload:commons-fileupload`
- `commons-io:commons-io`
- `org.apache.commons:commons-text`

### Notes

- `commons-io` is intentionally kept as `provided`, even though `tika-core` can depend on it transitively.
- `slf4j-api` is excluded from `tika-core` transitives because the platform already provides the API.
- The module uses `maven-dependency-plugin:analyze-only` to keep the declared dependency surface explicit.
- `Jahia-Depends: javascript-modules-engine,app-shell=4.0`: the editor extensions take React, i18next and `@jahia/ui-extender`
  from app-shell 4 (they are peer dependencies of the federated bundle, never bundled), so the module does not start on an
  earlier app-shell. App-shell 4.0 builds on Jahia 8.2.2, the floor of the modules.

### OSGi SPI surface

- Only `org.jahia.modules.formidable.engine.api` is exported from the bundle.
- That package is the public SPI for third-party modules and currently contains:
  - `FormAction`, `FormActionException`, `SubmittedFile` — the action SPI
  - `FieldAction`, `FieldActionRequest`, `FieldActionResult`, `FieldActionGateway` — the field-action SPI: the check of one field's value, in Java, and the gateway to the configured providers (see [field actions](field-actions.md))
  - `SubmissionResponseEnricher`, `AcceptedSubmission` — the response SPI: entries a module of its own adds to the JSON body of an accepted submission (see [how to enrich the submission response](../extension/how-to-enrich-the-submission-response.md))
  - `VisitorProfileSchema` — whether the profile server of a site declares a visitor profile property with a type a field holds; implemented by the jExperience integration, asked by the Forms import before it writes a profile mapping (see [Forms import](forms-import.md))
  - `ChoiceOptionsResolver` — the number of choices a choice field offers, counted as the views render it (manual list or options source); read by the jExperience integration for the checkbox's cardinality
  - `ChoiceOptionsSources` — whether the configuration declares an options source under a key, asked by the Forms import before it points a field at one
  - `FormResultsStore` — the results of a site as the engine keeps them: the results root, an entry's own ACL, the day split of its submissions, the name of a submission node, the readers synced from the form; what a module that writes results of its own (the Forms import) goes through, instead of the engine's storage classes
  - `CaptchaSetup` — whether the widget and its verification are both configured, asked by the Forms import before it adds a captcha field
  - `FmdbNodeType`, `FmdbMixin`, `FmdbProperty`, `FmdbNodeName` — the names of the content model, so a module names a node type once instead of copying the string (see `cnd-module-ownership.md`, "Naming these types from Java")
- All other `org.jahia.modules.formidable.engine.*` packages are internal implementation details with no compatibility promise.

### Technical debt: split SPI and runtime bundles

- Current state:
  - `formidable-engine` still ships both the public SPI (`org.jahia.modules.formidable.engine.api`) and the runtime implementation (servlet, pipeline, built-in actions, config service).
  - External modules should depend only on the SPI package, but they still wire to the same OSGi bundle as the runtime.
- Why this matters:
  - deploying a new `formidable-engine` bundle can refresh modules that import the SPI, even when only runtime internals changed
  - the SPI cannot be versioned independently from the engine implementation
  - the exported package boundary is now clean, but the bundle boundary is still broader than necessary
- Target architecture:
  - `formidable-api`
    - contains only stable SPI types such as `FormAction`, `FormActionException`, `SubmittedFile`, `SubmissionResponseEnricher`, `AcceptedSubmission`, and future public DTOs
    - intended as the compile-time dependency for external modules
  - `formidable-engine`
    - contains only runtime implementation
    - should no longer export the action SPI
- Decision:
  - do not split now
  - keep the current package-level SPI isolation as the intermediate step
  - revisit the split only if Formidable gains multiple external consumers or if OSGi refresh cascades become an operational issue

## `formidable-forms-import`

### Provided libraries

- `org.jahia.modules:formidable-engine` — `provided`, for the exported `api` package only (`FormResultsStore`, `CaptchaSetup`,
  `ChoiceOptionsSources`, `VisitorProfileSchema`, the `Fmdb*` names); imported as `org.jahia.modules.formidable.engine.api;version="[0.6,2)"`,
  the engine the import was split out of. `EngineBoundaryTest` reads the module's sources and refuses any other engine package:
  the whole engine jar is on the compile classpath, only the api resolves at runtime.
- `commons-fileupload` (the multipart upload of the export), `org.quartz-scheduler:quartz` (the dry run and the import are jobs
  of Jahia's scheduler), `org.json` — all `provided`, the platform ships them.
- `commons-lang:commons-lang` — referenced by the signatures of the JCR wrappers the unit tests mock, never called directly.

### Notes

- Nothing is exported (`Export-Package: !*`): the import is a feature, not a contract. `Jahia-Depends: formidable-engine,app-shell=4.0`:
  the engine for its api, app-shell 4 for the React, i18next and `@jahia/ui-extender` its jContent app takes from the host.
- The jContent app (the **Import** action of the Results page toolbar) is a federated bundle of its own, built like the
  engine's; what it needs of the page's own app (the UI context, a file size, a download, two queries) is copied, not shared.

## `formidable-jexperience-engine`

### Provided libraries

- `org.jahia.modules:jexperience` 3.4.0, the floor of the OSGi ranges below — compile-time API for
  `ContextServerService` and the Unomi `PropertyType`; `provided`, every transitive excluded. The jar is
  on Nexus' public group, but the parent pom its descriptor needs (`jexperience-parent`) is only on the
  enterprise group, so the module pom declares that repository and the build needs the matching server
  credentials (`.github/maven.settings.xml` in CI, a developer's own `settings.xml` locally). The
  `jexperience-ceiling` profile swaps in 4.2.1, the newest 4.x published, from Nexus' internal group behind
  the same credentials (see the ranges below).
- `org.jahia.modules:formidable-engine` — `provided`, for the exported `api` package only (`ChoiceOptionsResolver`,
  `VisitorProfileSchema`, the `Fmdb*` names); imported as `org.jahia.modules.formidable.engine.api;version="[0.6,2)"`.
  The floor is the first engine that holds every API type the module needs at runtime: `VisitorProfileSchema`
  came with 0.6, so a 0.5 engine, whose package the engine exports at its bundle version, must not satisfy the
  range. Constants of the `Fmdb*` classes never raise it: the compiler inlines them.
- `commons-lang:commons-lang` — referenced by the signatures of the JCR wrappers the unit tests mock,
  never called directly.
- `org.jahia.modules:graphql-dxm-provider` 3.2.0 and `io.github.graphql-java:graphql-java-annotations`
  (the parent's version) — `provided`, every transitive excluded, for the one GraphQL field the rules
  editor lists the profile properties through (`ProfilePropertiesQueryExtension`). Both ship with every
  Jahia 8.2; bnd computes the imports `[3.2,4)` and `[21.1,22)` from the compile versions.

### Notes

- OSGi imports: `org.jahia.modules.jexperience.admin;version="[3.4,5)"` (jExperience exports it at the
  module version) and `org.apache.unomi.api;version="[2.1,4)"` (jExperience embeds and exports the Unomi
  API of the jCustomer it pairs with: 2.1.0 in 3.4.0, 2.5.0 from 3.5 to 3.9, 3.0.0 in 4.2.1). The one
  bundle resolves on the 3.x line from 3.4 and on the 4.x line, and a 4.x upgrade resolves without a
  rebuild. The floor is where the measurement stops, not a hope: 3.4.0 is the oldest jar measured, and
  every member this module calls has the same JVM descriptor in 3.4.0, 3.5.2, 3.6.3, 3.7.1, 3.8.0, 3.9.0
  and 4.2.1 — `ContextServerService.isAvailable`, `getContextServerStatus`, `executeGetRequest`,
  `executePostRequest`, `executeDeleteRequest`; `PropertyType.getValueTypeId`, `isMultivalued`,
  `isProtected`; `Item.getItemId`; `MetadataItem.getMetadata`; `Metadata.getId`, `getName`,
  `getSystemTags`, `isHidden`, `isReadOnly` (javap on the jars and the `unomi-api` each embeds,
  2026-09-21). What the module needs beyond the API holds down the line too: every tracker function the
  client script calls exists in 3.4.0's `wem.min.js` (`getFormNamesToWatch`, `buildFormEvent`,
  `collectEvent`, `getLoadedContext`, `_registerCallback`, `digitalDataOverrides`,
  `requiredProfileProperties`, `wemLoaded`, `disableTrackedConditionsListeners`, `activateWem`); the two
  attributes that keep the tracker off a Formidable form are honoured everywhere — `data-form-id` by the
  initial scan of every 3.x, `data-wem-observed` by the form observer that appears in 3.7.1 (no observer
  before it, so nothing to keep off); the Form mappings screen of 3.4.0 writes the same rule shape; and
  Unomi 2.1.0's `PropertyHelper.setProperty`, like 2.5.0's and 3.0.0's, returns on a null value before any
  strategy — the guard the "unanswered field" contract relies on (#340). Exercised end to end on
  jExperience 3.9.0 + jCustomer 2.5.0 (PR #343): resolution, the 18 properties in the editor, the 4 rules,
  a profile written and read back, the tracker sending. The ranges are held by two builds, one per end, not
  by that one session. The module and its tests compile against the floor, 3.4.0, so a call to a member
  that exists only on the 4.x line (`ContextServerStatus.isNotInError()`) fails the build instead of a
  customer's bundle. The `jexperience-ceiling` profile, run by the CI as a second step on every change,
  recompiles them against 4.2.1, so a call to a member the 4.x line removed fails too: 3.4.0 has members
  4.2.1 has not, `ContextServerStatus.isAlreadyInError()`, `EventService.getEventProperties()` and
  `ClusterService.sendEvent(Serializable)` among them (javap on both jars). Until 2026-10-06 the default
  build compiled against 4.2.1 and a `jexperience-floor` profile held the floor; the default now holds the
  floor, the end a developer's own build checks too. The first version of the module, 2026-09-14,
  declared `[4,5)` and `[3,4)` although its documentation announced the ranges open to 3.4+: on any 3.x
  the bundle did not resolve.
- `maven-dependency-plugin:analyze-only` with `failOnWarning`, as in the engine.
- The mapping rules are built and compared as plain maps: no import of Unomi's rule, condition or action packages, and no JSON library for them (jExperience's admin client serialises the maps). `org.json` is `provided`, as in the engine: the render filter reads the stored conditional-logic rules with it to list the profile properties they read, and the golden-rule test parses the expected JSON.
- `jahia-depends`: `formidable-engine` (the marker mixin), `formidable-elements` (`fmdb:form`, the type the publication listener and the render
  filter apply to), `jexperience`, `graphql-dxm-provider` (the rules editor's list of profile properties) and `app-shell=4.0` (the React,
  i18next and `@jahia/ui-extender` the rules editor's federated bundle takes from the host). The GraphQL
  imports stay mandatory: the provider ships with every Jahia 8.2 and the jExperience integration needs it as the rest of
  Jahia's UI does, so an optional import would only guard a platform without its GraphQL API.
- `org.json` is imported as `version="0"`, any version: bnd otherwise pins the one the build compiled against
  (`[20231013.0,20231014)`, a date, not a semantic version), and the bundle would not resolve on a Jahia that exports
  another. Naming the package without a version is not enough, bnd still adds the pin; the engine's import carries it.

### OSGi SPI surface

- **Nothing is exported.** No module consumes the listener, the catalog or the initializer, and an
  exported package is a compatibility promise (see the engine's section above). `SubmissionResponseEnricher`
  landed in the **engine's** `api` package instead of this module's: the servlet calls it, so it is the
  engine's contract, and this module is one of its implementations.

## `jahia-test-module/formidable-test-module-templateset-jsp`

### Provided libraries

- `org.jahia.server:jahia-impl`
  - declared with global transitive exclusions
- `org.jahia.server:jahia-taglib`
- `javax.servlet:jstl`
- `javax.servlet:javax.servlet-api`

### Notes

- This module is JSP-only, so some dependencies are used by JSP/taglib resources rather than Java source imports.
