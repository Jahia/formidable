# AGENTS.md
<!-- Build ID: 5445d7d19ae2 -->
<!-- APM Version: 0.14.1 -->
<!-- Source: local -->

## Project Overview

**Formidable** is Jahia's form management solution (replacement for Jahia Forms). It enables form creation with multi-step support, fieldsets, 14 core field types (plus 7 optional ones in formidable-extended-inputs), conditional logic, CAPTCHA, and a pluggable action pipeline (save to JCR, email, forward to endpoint).

### Monorepo Structure

Yarn 4 workspaces + Maven multi-module. Toolchain: Java 17 (Temurin), Node LTS, Yarn 4, Maven 3 (see `mise.toml`).

| Module | Role | Tech |
|---|---|---|
| `formidable-elements/` | Front-end — form rendering (React 19 SSR + client hydration via Islands) | Vite, `@jahia/vite-plugin`, TypeScript |
| `formidable-engine/` | Java/OSGi action pipeline + editor extensions (custom selectors, form results panel) | Maven bundle, `@jahia/vite-federation-plugin` (Module Federation, React 18) |
| `formidable-extended-inputs/` | Optional field types (card, consent, phone, password, switch, rating, scale) | Vite, TypeScript |
| `formidable-jexperience-engine/` | jExperience integration: the profile mapping of fields (editor section fed by jCustomer's profile properties), the mapping rule kept in sync with publication, the submission event sent by the browser through jExperience's tracker; later the prefill — see `docs/architecture/jexperience-integration.md` | Maven bundle, depends on `formidable-engine` and `jexperience` |
| `formidable-forms-import/` | The import of the forms and results of Jahia Forms (Java + a jContent app): the Import button and dialog of the Results page, the dry run and import jobs, the converters of the export; compiles against the engine's api only | Maven bundle, `@jahia/vite-federation-plugin` |
| `formidable-quarantine/` | The optional quarantine of the uploads: the hold of a form with the switch on (ranking 100, owns every held form of a site that has the module), the quarantine tree (`fmdbq:`), the run of the checks, the release and the operations of a manager, the manager screen in jContent and its GraphQL API (`formidableQuarantine(siteKey)`), the scheduled purge, the review digest e-mail and the download of a held file; creates the site roles `formidable-quarantine-manager` and `formidable-quarantine-file-access`; ships one check, the allow-list check `fmdbq:allowListCheck`; exports the check API (`org.jahia.modules.formidable.quarantine.api`) that a check module implements — see `docs/architecture/quarantine.md` | Maven bundle, `@jahia/vite-federation-plugin`, depends on `formidable-engine` and `graphql-dxm-provider` |
| `packages/formidable/` | The npm package `@jahia/formidable-library`: the rendering contract (help text, validation attributes, input mask, choice options — the latter's resolution under the `/server` entry point) every view is built on. Consumed as `workspace:*` inside the monorepo (a plain version range would still resolve to the workspace), published to npm by the release workflow | TypeScript (tsc, nodenext), vitest |
| `jahia-test-module/` | Test modules for Cypress: a JSP template set (Java), a tsx template set, and the two third-party extension examples: `formidable-test-module-samples-tsx` (definitions, editor overrides, views — copyable, its README says what to change) and `formidable-test-module-samples-java` (an external `FormAction`, two contextual form actions on either side of the sensitive-value boundary — `SensitiveConsumerFormAction` opts in, `SensitiveNonConsumerFormAction` does not —, the samples of the hold of the uploads — `SampleSubmissionHold`, a hold that releases at once, and `UploadObserverFormAction`, a deferrable action —, the receiver of a forward target for the suite (`ForwardSinkServlet`), five field actions — blocked words, email domain, Experian, ZeroBounce, and a password policy that runs on a sensitive field (`PasswordPolicyFieldAction`) — with the two providers' doubles registered as servlets, a choicelist initializer, content-integrity checks). `formidable-test-module-quarantine` holds the stub checks of the tests of `formidable-quarantine`, in its own namespace `fmdbquar:`, and the "run now" endpoint of the specs, never for production: it keeps no hold and writes no quarantine tree (its README) | Maven, Vite |
| `tests/` | Cypress E2E suite (not a Maven module) | Cypress 14, `@jahia/cypress` |

### Key Documentation

Architecture decisions and internal flows are documented in `docs/`:
- `form-submission-flow.md` — request lifecycle, pipeline steps, server-side safeguards, the sensitive fields (step 9a) and the decision log of the engine-wide choices
- `how-to-create-form-action.md` — step-by-step guide for a custom `FormAction` OSGi service
- `how-to-create-field-action.md` — step-by-step guide for a custom `FieldAction` OSGi service (a check of one field's value)
- `how-to-extend-views-and-elements-from-third-party-module.md` — rendering contract for external views and custom elements
- `cnd-module-ownership.md` — where JCR types belong (`formidable-elements` vs `formidable-engine`)
- `mixin-catalogue.md` — every mixin the modules declare: what it says, who reads it, which types carry it, what a type of your own declares
- `error-codes.md` — server-side error codes (FMDB-xxx)
- `captcha-server-side-validation.md` — provider verification and token handling
- `configuration.md` — the five configuration files of the engine, one per theme, the Forms import module's own, and how the single file of earlier builds is carried over
- `forms-import.md` (administration) — importing the forms and results of Jahia Forms from the Results page

## Global Instructions

# Jahia JavaScript Module Development

## Context

You are helping develop a **Jahia JavaScript Module** — a React-based template set for Jahia 8+. The module renders content from Jahia's JCR (Java Content Repository) using server-side React components (`.server.tsx`) and optional client-side islands (`.client.tsx`). Content is modelled in CND files, managed via Page Builder or jContent, and queried with JCR-SQL2 or GraphQL.

## Agent Principles

1. **Always invoke a skill before any Jahia task** — skills are the canonical source of patterns, gotchas, and API syntax. Never operate from memory alone.
2. **Never use `yarn dev` from an agent** — it is an interactive file watcher for human developers only. Always deploy with `yarn build && yarn jahia-deploy` (one-shot, non-interactive).
3. **Never hardcode URLs** — all navigable links must come from contributed content (JCR nodes, `j:linkType`, `buildNodeUrl`). This is a CMS: content owns the URLs.
4. **Never use `j:linkType: "external"` for internal pages** — use `"internal"` + `j:linknode`. External URLs break on environment changes, language switches, and vanity URL rewrites.
5. **Always verify before creating** — check that content types are deployed, site keys are correct, and area structures exist before attempting GraphQL mutations.
6. **All props are optional at runtime** — even mandatory CND fields. Always guard against `undefined` in views.
7. **Always include `-H "Origin: http://localhost:8080"` in every GraphQL curl** — omitting it returns `Permission denied` even with correct credentials.
8. **Build accessible HTML from the start** — every view must use semantic HTML (`<main>`, `<header>`, `<nav>`, `<footer>`, `<section>`, `<article>`), include exactly one `<h1>` per page, use a strict heading hierarchy (h1 → h2 → h3), add `alt` text to every `<img>`, and use sufficient colour contrast (≥ 4.5:1 for body text). Baking this in during authoring is faster than a post-hoc audit.
9. **Run one accessibility audit at the end** — after all components are built and content is published, invoke `/jahia-dev-accessibility` once to catch any remaining violations. Do not audit after every individual component; it wastes time on pages that are not yet complete.
10. **Batch builds and deploys** — build all components together, then run `yarn build && yarn jahia-deploy` once rather than after each individual component. Deploy once before populating content.

## Formidable Conventions

### CND Namespaces & Ownership

- `fmdb:` — concrete types (`fmdb:form`, `fmdb:step`, `fmdb:inputText`, …)
- `fmdbmix:` — mixins (`fmdbmix:formElement`, `fmdbmix:formAction`, `fmdbmix:captchaProtectedForm`, …)

CND locations:
- **Shared global types** (mixins, validation messages): `formidable-elements/settings/definitions.cnd`
- **Component-specific types**: `formidable-elements/src/components/<ComponentName>/definition.cnd`
- **Action & engine types** (actions, submissions, results, logic): `formidable-engine/src/main/resources/META-INF/definitions.cnd`

See `docs/architecture/cnd-module-ownership.md` for the decision framework. Every mixin, with what it says and who reads it:
`docs/architecture/mixin-catalogue.md`.

### Component File Layout

Every component lives in `formidable-elements/src/components/<ComponentName>/`:

```
ComponentName/
├── definition.cnd          ← JCR type declaration
├── default.server.tsx      ← jahiaComponent() SSR view
├── Component.client.tsx    ← (optional) interactive Island
├── Component.client.module.css  ← (optional) CSS Module
└── types.ts                ← (optional) prop interfaces
```

Field types are nested under `Input/`: `Input/Text/`, `Input/Checkbox/`, `Input/Email/`, `Input/File/`, etc.

### CSS Conventions

- All class names use the `fmdb-` prefix (e.g. `fmdb-form`, `fmdb-form-group`, `fmdb-form-control`)
- Structural classes = plain strings; scoped overrides = CSS Modules (`*.module.css`) imported as `classes`
- Both coexist: `<div className={clsx("fmdb-form-group", classes.group)}>`
- **Never rename `fmdb-` classes** — Cypress tests target them directly

### Island Boundary

The `<Island>` is the SSR-to-client hydration boundary. **Props must be serialisable** — never pass `JCRNodeWrapper` objects. Extract scalars server-side with `getNodeProps()`.

### i18n

`react-i18next`, namespace `formidable-elements`, key prefix = node type name (e.g. `fmdb_form`, `fmdb_inputCheckbox`). Translation files: `formidable-elements/settings/locales/{en,fr}.json`.

### Action Pipeline (Java)

The public API — custom actions, the submission response, the names of the content model — lives in `formidable-engine/src/main/java/org/jahia/modules/formidable/engine/api/`:
- `FormAction.java` — strategy interface (`getNodeType()` + `execute()`)
- `FormActionException.java` — exception with HTTP status (`badRequest()`, `serverError()`)
- `SubmittedFile.java` — file upload abstraction
- `FieldAction.java` + `FieldActionRequest.java` + `FieldActionResult.java` — one field's value judged server-side, at the pre-check and at submission (`getNodeType()` + `execute()`); `consumesSensitiveValues()` (default `false`) is the opt-in to run on a sensitive field
- `FieldActionTypes.java` — the field-action types a site offers, and `consumesSensitiveValues(type)` (a default method, `false`): whether the Java action registered for a type runs on a sensitive field, which the views ask
- `QualifierTypes.java` — the check types a site offers under the **Quarantine checks** list, which the checks zone of the Page Builder reads
- `FieldActionGateway.java` — the one way a field action reaches its service, handed an `Endpoint` read from its module's own configuration
- `ProviderFieldAction.java` + `EmailVerificationFieldAction.java` + `EmailAddress.java` — the shape of an action behind a provider, its email specialisation, the address parsing
- `ChoiceOptionsResolver.java` — how many choices a choice field offers, counted as the views render it
- `FormResultsStore.java` — the results of a site as the engine keeps them (root, an entry's own ACL, day split, submission names, readers synced from the form), for a module that writes results of its own: the Forms import, to become a module
- `CaptchaSetup.java` — whether the captcha widget and its verification are both configured
- `ChoiceOptionsSources.java` — whether the configuration declares an options source under a key
- `ContextualFormAction.java` + `FormActionContext.java` + `FormActionResult.java` — a `FormAction` that gets the response, the locale and site, and may return a redirect (a path of this server, or an http(s) URL read from the configuration) or a message for the browser. `ContextualFormAction#sensitiveFieldsConsumed(actionNode)` (default `SensitiveFields.none()`) returning `SensitiveFields.all()` is the only way a form action receives the values of `fmdbmix:sensitiveField` fields, in `FormActionContext.sensitiveParameters()` and `sensitiveParameter(name)`
- `SubmissionHold.java` + `HeldSubmission.java` + `SubmissionOrigin.java` + `SubmissionHoldException.java` — the extension point of a module that holds a submission with its uploads, on a form whose switch `fmdbmix:quarantine` is on, and what the module receives
- `DeferredActions.java` + `DeferredActionException.java` + `DetachedRequestException.java` — the service that runs the actions after release of a form for the hold that releases a submission, the failure that names the action to resume from, and the failure of an action that asks the stand-in of the request for what it does not have (`docs/architecture/form-submission-flow.md`, "The hold of the uploads", and ADR 0002)
- `SensitiveFields.java` — the closed type of that opt-in: a final class with a private constructor, built only by `none()` and `all()`; a module reads a selection (`selectsAll()`) and never builds one
- `RedirectTargets.java` — the two rules of a redirect target: a path of this server, or an absolute http(s) URL read from the configuration
- `PageLinks.java` — the URL of a page as the platform prints it (URL rewriting, vanity URLs), for an action that sends the visitor to a page
- `SubmissionResponseEnricher.java` + `AcceptedSubmission.java` — entries a module of its own adds to the JSON body of an accepted submission
- `FmdbNodeType.java` — the primary types the engine's CND declares (logic storage, built-in actions, submission storage)
- `FmdbMixin.java` — every mixin it declares, the extension surface a third-party type opts into
- `FmdbProperty.java` — the properties another module reads on that content
- `FmdbNodeName.java` — the child node names another module walks on that content

The four name holders are used qualified (`FmdbMixin.TEXT_FIELD`), never statically imported — the class states the kind, the constant the thing (`docs/architecture/cnd-module-ownership.md`, "Naming these types from Java").

Built-in actions: `SaveToJcrFormAction`, `SendEmailNotificationFormAction`, `SendEmailContentFormAction`, `ForwardSubmissionFormAction`, `RedirectFormAction` (five — captcha is not an action: it is a mixin plus OSGi config, verified by the pipeline before the actions run).

### Sensitive values

A sensitive value is the value of a field whose type declares `fmdbmix:sensitiveField` (`fmdbext:password`). The pipeline splits the accepted values at step 9a, and only code that opts in from Java ever receives the sensitive map (`docs/architecture/form-submission-flow.md`, "Sensitive fields", and its decision log, rows D1 to D4).
- A field type whose value is a secret declares `fmdbmix:sensitiveField`, and never `fmdbmix:profileMappableField`, `fmdbmix:textField` nor `fmdbmix:fileField` (`scripts/check-field-markers.mjs` refuses each pair; the runtime ignores the mapping and the logic source of a sensitive type, logs one warning per type that also declares `fmdbmix:fileField`, and hands the uploads of a sensitive field to no action).
- After step 9a, actions, enrichers and log lines read the public map (`publicParameters`). Only the checks (the required check and the field actions) read every value, and only the dispatch of an action that opts in reads the sensitive map.
- A form action opts in only through `ContextualFormAction#sensitiveFieldsConsumed(actionNode)` returning `SensitiveFields.all()`, a field action only through `FieldAction#consumesSensitiveValues()`. Never through a mixin. Neither stores, mails, logs nor returns a sensitive value; an action that relays values elsewhere (a CRM sync, a forward) never opts in.
- A log line names fields, never values.
- On a sensitive field, the engine renders `${value}` in a field action's rejection message as the empty string: the engine writes that message from the contributor's text, so it never prints the password. The verdict cache keeps no entry keyed by the value. A field action that opts in is trusted with how it calls its service.
- **Review check**: a change that adds a field type, a form action, a field action, a response enricher or a log line on the submission path keeps sensitive values out of it: a secret type carries the marker; nothing new reads the raw parsed map; a new opt-in is justified and keeps the value to itself; nothing that has not opted in echoes a value into a message, a cache key, a header or a log.

### The hold of the uploads

A form whose switch **Hold uploads in quarantine** is on (`fmdbmix:quarantine`) hands its uploads to no action of the request (`docs/architecture/form-submission-flow.md`, "The hold of the uploads").
- The switch decides, never the code of an action: no action opts in to the uploads of such a form.
- The pipeline reads the switch once, before it runs the first action. Never move that decision into the loop.
- The hold fails closed: a submission with an upload is refused with FMDB-018, before any action runs, when no `SubmissionHold` service is installed or when the hold takes no submission of the form (`admit`), and `uploadsRequireQuarantine=true` hands the uploads of a form with the switch off to no action.
- In read-only maintenance, a form with the switch on answers FMDB-014 whatever its actions: the hold writes, and step 5 runs before the body says whether an upload came. The pipeline and the form view (`readOnlyActions.server.ts`) decide it the same way.
- An action type runs after release only when it declares `fmdbmix:deferrableAction`. Its code reads nothing of the request but the three values of `SubmissionOrigin`, and writes nothing to the response.
- A hold keeps the bytes outside the file model until every check qualified a file or a manager with an explicit permission released it, and sends them nowhere but to the checks. A hold may also let a reviewer with an explicit permission download a file under review: `formidable-quarantine` offers it to a holder of both `formidableQuarantineManage` and `formidableQuarantineFileAccess` on the site, or to a server administrator, while the setting `fileAccess`, `none` by default, allows it ([File access by a reviewer](docs/architecture/quarantine.md#file-access-by-a-reviewer)).
- **Review check**: a change on the dispatch of the actions keeps `FormSubmissionPipelineHoldTest` and `DeferredActionsServiceTest` green, and a new built-in action declares `fmdbmix:deferrableAction` only with a test that runs it against `DetachedRequest`.

### Reading a Jahia Forms export

`formidable-forms-import` reads the nodes that Jahia Forms 3.x writes (`docs/architecture/forms-import.md`, "Source model (Forms 3.x)"). Each name it reads comes from what Forms writes, never from what the Forms editor shows.
- An option of a Forms field, rule or action is a child node named after the key that the `.wzd` of its type declares, in the block `properties` or `propertiesI18n` (`forms-core`, `src/main/resources/fcnt_<type>/html/<type>.wzd`). The design view binds the same key (`ng-model="input.validations[validationName].rangelengthmin"`), and a rule's JS reads it (`rule.rangelengthmin`).
- A key of `forms-core_en.properties` is never an option name: it labels the editor. `fcnt_rangeLengthValidation.designView.min` is the label of the option `rangelengthmin`. The import once read `min` and `max` from those keys and dropped the bounds of every length rule; [formidable#482](https://github.com/Jahia/formidable/issues/482) tracks the same bug on the value rule, the pattern and the hidden value.
- A value that the `.wzd` does not declare is a property of the field node, which the export writes as an attribute, such as `choiceField`.
- A test or a hand-written export writes an option under the literal name that Forms writes, never through an import constant, so that the test checks the import against Forms and not against itself.
- **Review check**: a change that reads a Forms option or property cites the `.wzd`, the design view or the Forms CND it was read from.

### Adding a New Field Type

1. Create `formidable-elements/src/components/Input/MyField/definition.cnd`:
   ```cnd
   [fmdb:myField] > jnt:content, fmdbmix:element, fmdbmix:submittableField, fmdbmix:profileMappableField
   ```
   `fmdbmix:submittableField` (engine marker) says the field submits a value: it is what offers the field-actions switch in the field's editor — declare it on every field with a value (never on a file field, a button or a container). `fmdbmix:profileMappableField` (engine marker) lets an author map the field to a jCustomer profile property when the jExperience module is deployed — declare it on every field whose value a profile could hold (never on a file field). Add the value-kind mixin (`fmdbmix:textField`, `fmdbmix:numberField`…) that matches what the field submits. A field whose value is a secret declares `fmdbmix:sensitiveField` instead of `fmdbmix:profileMappableField`, and never `fmdbmix:textField` (whose only use is conditional logic) nor `fmdbmix:fileField`. Another value kind (`fmdbmix:numberField`…) is allowed for the server's format check, and never makes the field a logic source (see "Sensitive values").
2. Create `default.server.tsx` with `jahiaComponent({ componentType: "view", nodeType: "fmdb:myField", name: "default" }, ...)`
3. HTML `name` = `currentNode.getName()`; HTML `id` = `input-${currentNode.getIdentifier()}`

### Adding a New Action Type

1. Add CND to `formidable-engine/src/main/resources/META-INF/definitions.cnd`:
   ```cnd
   [fmdb:myAction] > jnt:content, fmdbmix:formAction, mix:title
   ```
2. Create Java class with `@Component(service = FormAction.class)` implementing `FormAction`
3. Read config from `actionNode` properties, not from hardcoded values
4. If the action never writes to the repository, also extend `fmdbmix:readOnlyCompatibleAction`;
   otherwise its forms are blocked (FMDB-014) while the platform is in read-only maintenance
   (see `docs/extension/how-to-create-form-action.md`)
5. The action never receives a sensitive value unless it is a `ContextualFormAction` whose `sensitiveFieldsConsumed`
   opts in, with the duty that goes with it (see "Sensitive values")

## Developer Commands

```bash
# Install dependencies (from repo root)
yarn install

# Front-end build (formidable-elements)
cd formidable-elements && yarn build

# Watch mode (rebuild + auto-redeploy to local Jahia)
cd formidable-elements && yarn dev

# Editor extension build (formidable-engine JS)
cd formidable-engine && yarn build

# Full Maven build (all modules)
mvn clean install

# Start local Jahia via Docker
# a running Jahia 8.2.2+ on localhost:8080 (this module ships no compose file; tests/docker-compose.yml exists for CI)

# Cypress tests (Jahia must be running on localhost:8080)
cd tests && yarn e2e:ci      # headless
cd tests && yarn e2e:debug   # interactive (Cypress UI)

# Manual-testing playground — when someone asks for "the playground" or to
# "rebuild the test set", this is the command they mean (see tests/README.md)
cd tests && yarn playground

# Lint / format (from repo root or any workspace)
yarn lint
yarn format
```

## Test Conventions

- Test suites: `tests/cypress/e2e/{fields,validation,security,actions,integrity,logics,migrations,quarantine}/`
- Page objects: `tests/cypress/page-object/` (Form.ts, Fieldset.ts, per-element wrappers in `elements/`)
- Typed JCR node factories per element type: `tests/cypress/support/fixtures/` (`tests/cypress/fixtures/` holds raw files, groovy scripts and XML imports)
- Tests create JCR content via `addNode()`, navigate into the jContent preview iframe, assert against `fmdb-` CSS selectors
- Disabled specs use `.cy.ts.disabled` extension
- Scenario documents: `tests/scenarios/` (coverage summaries + regression scenarios)

## Skill Map

Skills are stored in `.agents/skills/`. Each skill has a `SKILL.md` file with detailed instructions. Start with `/jahia` if unsure where to begin.

### Development

| Skill | Purpose |
|-------|---------|
| `/jahia-dev` | Entry point — detect project state, guide to next step |
| `/jahia-dev-create-template-set` | Scaffold a new Jahia JS module |
| `/jahia-dev-start-local` | Start Jahia locally (Docker or bare metal) |
| `/jahia-dev-build-component` | Build a complete component (CND + view) — start here |
| `/jahia-dev-define-content-type` | Define a CND content type + types.ts |
| `/jahia-dev-create-view` | Implement a React view (.server.tsx + CSS Module) |
| `/jahia-dev-create-page-template` | Create a page template with Areas |
| `/jahia-dev-query-content` | Write JCR-SQL2 queries and useJCRQuery |
| `/jahia-dev-review` | Code review: 8 critical checks, 9 warnings, 11 suggestions |
| `/jahia-dev-accessibility` | Audit live pages with axe-core, fix WCAG 2.1 AA violations |
| `/jahia-dev-screenshot` | Screenshot reference + local render for visual comparison |
| `/jahia-dev-debug` | Debug build/deploy/runtime errors end-to-end |
| `/jahia-dev-cypress` | Scaffold and write Cypress E2E tests for Jahia JS modules |
| `/jahia-dev-import-from` | Build a component inspired by an external URL |
| `/jahia-dev-ui-extension` | Build Jahia back-office UI extensions (actions, panels, dialogs) |
| `/jahia-dev-osgi-module` | Conventions for Jahia OSGi/Java bundle modules |
| `/jahia-dev-jexperience` | Integrate with jExperience and jCustomer |
| `/jahia-dev-apis` | Jahia API reference |
| `/jahia-dev-ops` | Operational tooling |
| `/jahia-dev-java` | Java-specific development patterns |
| `/jahia-dev-properties` | Jahia property handling |

### Content Management

| Skill | Purpose |
|-------|---------|
| `/jahia-content` | Entry point — detect site state, route to content operations |
| `/jahia-content-explore-structure` | Map content types, properties, enums on an unknown site |
| `/jahia-content-query-content` | List and inspect content via GraphQL |
| `/jahia-content-create-content` | Create nodes, folders, articles, bulk-populate |
| `/jahia-content-move-content` | Restructure the content tree |
| `/jahia-content-translate-content` | Translate existing nodes to a new language and publish |

### Java Backend Review

| Skill | Purpose |
|-------|---------|
| `/jahia-review-java` | Full 6-pass review of a Jahia Java/backend module |
| `/jahia-java-security` | Security model — Security Filter, CSRF Guard, ACLs, captcha |
| `/jahia-java-osgi` | OSGi component patterns — @Component, @Reference, lifecycle |
| `/jahia-java-jcr` | JCR patterns — sessions, workspaces, nodes, mixins, versioning |
| `/jahia-java-concurrency` | Thread safety — volatile, locking, atomics, CopyOnWriteArrayList |
| `/jahia-java-persistence` | Persistence — JPA/Hibernate with JCR, N+1, transactions |

## Canonical References

Always fetch these when uncertain about version-sensitive topics:

| Topic | URL |
|-------|-----|
| Getting started / dev environment | https://academy.jahia.com/tutorials-get-started/front-end-developer/setting-up-your-dev-environment |
| Hero section tutorial | https://academy.jahia.com/tutorials-get-started/front-end-developer/making-a-hero-section |
| Blog / content listing | https://academy.jahia.com/tutorials-get-started/front-end-developer/making-a-blog |
| Page templates | https://academy.jahia.com/tutorials-get-started/front-end-developer/the-about-us-page |
| i18n (CND attribute, useTranslation, language switcher) | https://academy.jahia.com/documentation/jahia-cms/jahia-8-2/developer/javascript-module-development/preparing-for-internationalization-i18n |
| GraphQL API | https://academy.jahia.com/documentation/developer/jahia/8/api-documentation/graphql-api |
| Native Jahia mixins & node types | https://github.com/Jahia/jahia/tree/master/war/src/main/webapp/WEB-INF/etc/repository/nodetypes |
| JavaScript modules monorepo | https://github.com/Jahia/javascript-modules |
| Developer training | https://github.com/Jahia/developer-training/blob/main/js-training/slides.md |
| Integration best practices | https://github.com/Jahia/gautier-braindump/blob/main/articles/integration-best-practices/README.md |

## Local Development URLs

When Jahia is running at `http://localhost:8080` (default credentials: `root` / `root1234`):

- **Login**: http://localhost:8080/cms/login
- **Page Builder**: http://localhost:8080/jahia/page-builder
- **jContent**: http://localhost:8080/jahia/jcontent
- **GraphQL playground**: http://localhost:8080/modules/graphql
- **JCR browser**: http://localhost:8080/modules/tools/jcrBrowser.jsp
- **Definitions browser**: http://localhost:8080/modules/tools/definitionsBrowser.jsp

---


