import {FORMIDABLE_TEST_SITE} from './fixtures'

/**
 * Formidable modules required by the runtime and editor features under test.
 */
export const FORMIDABLE_MODULE_IDS = [
	'formidable-elements',
	'formidable-engine',
	'formidable-extended-inputs',
	'formidable-test-module-samples-java'
] as const

/**
 * The contents folder of the test site: what a form reads, never a form (option roots, texts, folders).
 */
export const CONTENT_PATH = `/sites/${FORMIDABLE_TEST_SITE.key}/contents`
/**
 * The forms folder of the test site, the only place a form can be created: the import of the engine puts it on
 * the site when the site setup enables the module, and createFormNode puts its forms there.
 */
export const FORMS_PATH = `/sites/${FORMIDABLE_TEST_SITE.key}/formidable/forms`
export const SITE_HOME_PATH = `/sites/${FORMIDABLE_TEST_SITE.key}/home`

/**
 * The Formidable accordion of jContent, as JContent.visit takes it: the Forms list (a form opens under it)
 * and the Results page.
 */
export const FORMS_JCONTENT_PATH = 'formidable/formidable/forms'
export const RESULTS_JCONTENT_PATH = 'formidable/formidable-results'
export const RESULTS_PAGE = `/jahia/jcontent/${FORMIDABLE_TEST_SITE.key}/en/${RESULTS_JCONTENT_PATH}`

/**
 * The form submission servlet and its logic-state declaration header, as the
 * production runtime uses them. Shared by every spec crafting or intercepting
 * direct submissions, so a rename is one edit.
 */
export const DIRECT_SUBMIT_PATH = '/modules/formidable-engine/form-submit'
/** The field-action pre-check the form island asks as the visitor leaves a field carrying actions, or before the submission. */
export const FIELD_ACTION_PATH = '/modules/formidable-engine/field-action'
/** The samples module's double of Experian Email Validation, a provider over plain HTTP on the instance itself. */
export const EXPERIAN_STUB_PATH = '/modules/formidable-samples/experian-stub'
/** The samples module's double of ZeroBounce, a provider that reads its key off the URL. */
export const ZEROBOUNCE_STUB_PATH = '/modules/formidable-samples/zerobounce-stub'
export const LOGIC_STATE_HEADER = 'X-Formidable-Logic-State'

/**
 * The local calendar day shifted by offsetDays, as yyyy-MM-dd — the same clock
 * the browser evaluator reads (and the server's, in CI). Never toISOString,
 * which reads the UTC day and shifts around midnight for non-UTC runners.
 * Shared so every spec reasoning about "today" agrees on the same day; no offset is today.
 */
export const localDay = (offsetDays = 0): string => {
	const date = new Date()
	date.setDate(date.getDate() + offsetDays)
	const month = String(date.getMonth() + 1).padStart(2, '0')
	const day = String(date.getDate()).padStart(2, '0')
	return `${date.getFullYear()}-${month}-${day}`
}
