import {createSite, deleteSite, enableModule} from '@jahia/cypress';
import {FORMIDABLE_MODULE_IDS} from '../../support/constants';
import {FORMIDABLE_TEST_SITE, createPublishedLiveFormPage, getAllowListCheckNode, getSaveToJcrActionNode} from '../../support/fixtures';
import {expectSuccessResponse, postDirectMultipartSubmission, withSameOriginHeaders} from '../security/support';
import {
	HeldSubmissionRecord,
	SubmittedFile,
	fields,
	quarantineGraphql,
	readHeldSubmissions,
	setQuarantineRunPeriod,
	setUploadsRequireQuarantine,
	submissionWithFile
} from './support';

const PRODUCT_MODULE_ID = 'formidable-quarantine';
const SAMPLES_MODULE_ID = 'formidable-test-module-samples-java';
const ENGINE_MODULE_IDS = FORMIDABLE_MODULE_IDS.filter(moduleId => moduleId === 'formidable-elements' || moduleId === 'formidable-engine');
const TEMPLATE_SET_ID = FORMIDABLE_TEST_SITE.config.templateSet;
const SHORT_PERIOD_SECONDS = 2;
const SCHEDULED_RUN_TIMEOUT = 60000;
const UNDECIDED_STATES: Array<HeldSubmissionRecord['state']> = ['held', 'checking', 'releasing'];
const DECIDED_STATES: Array<HeldSubmissionRecord['state']> = ['completed', 'rejected'];

const NOTE: SubmittedFile = {name: 'note.txt', mimeType: 'text/plain', text: 'A plain text note.'};
const SCAN: SubmittedFile = {name: 'scan.pdf', mimeType: 'application/pdf', text: '%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n'};

type InstalledModulesAnswer = {jcr: {nodeByPath: {property: {values: string[]} | null} | null}};

// the sample hold ranks above the product for the whole platform, whatever modules the site lists
const setSamplesBundle = (state: 'active' | 'stopped'): void => {
	cy.executeGroovy('groovy/setModuleBundleState.groovy', {__MODULE_ID__: SAMPLES_MODULE_ID, __STATE__: state})
		.should('not.contain', '.failed');
};

const installedModules = (): Cypress.Chainable<string[]> =>
	quarantineGraphql<InstalledModulesAnswer>(
		'query($path: String!) { jcr { nodeByPath(path: $path) { property(name: "j:installedModules") { values } } } }',
		{path: `/sites/${FORMIDABLE_TEST_SITE.key}`}
	).then(response => {
		expect(response.status, 'HTTP status of the read of the modules').to.eq(200);
		expect(response.body.errors, 'GraphQL errors of the read of the modules').to.equal(undefined);
		const values = response.body.data?.jcr?.nodeByPath?.property?.values;
		if (!values) {
			throw new Error(`The site ${FORMIDABLE_TEST_SITE.key} has no j:installedModules: ${JSON.stringify(response.body)}`);
		}
		return values;
	});

const heldWithFile = (held: HeldSubmissionRecord[], fileName: string): HeldSubmissionRecord => {
	const found = held.filter(submission => submission.items.some(item => item.fileName === fileName));
	expect(found, `held submissions with ${fileName}`).to.have.length(1);
	return found[0];
};

const statesOf = (held: HeldSubmissionRecord[]): string => JSON.stringify(held.map(submission => submission.state));

describe('Quarantine - 86 Q64 The product alone holds, checks on schedule and releases or rejects', () => {
	before(() => {
		deleteSite(FORMIDABLE_TEST_SITE.key);
		createSite(FORMIDABLE_TEST_SITE.key, FORMIDABLE_TEST_SITE.config);
		[...ENGINE_MODULE_IDS, PRODUCT_MODULE_ID].forEach(moduleId => enableModule(moduleId, FORMIDABLE_TEST_SITE.key));
		setUploadsRequireQuarantine(false);
		setSamplesBundle('stopped');
		// the wait comes in the test, on the state of the submissions: with the run off, Q64 fails there
		setQuarantineRunPeriod(SHORT_PERIOD_SECONDS, false);
	});

	beforeEach(() => {
		cy.login();
	});

	afterEach(() => {
		cy.logout();
	});

	after(() => {
		cy.login();
		// waits until the scheduler holds no run, so that no scheduled call touches the submissions of the next spec
		setQuarantineRunPeriod(0);
		setSamplesBundle('active');
	});

	it('Q64: the scheduled run releases an allowed file and rejects another, with the allow-list check alone', () => {
		installedModules().then(modules => {
			expect(modules, 'modules of the site').to.include(PRODUCT_MODULE_ID);
			expect(modules.filter(moduleId => moduleId.startsWith('formidable-test-module')), 'test modules of the site')
				.to.deep.equal([TEMPLATE_SET_ID]);
		});

		createPublishedLiveFormPage('quarantine-product-alone-form', 'Quarantine product alone form', fields(), undefined, undefined, {
			qualifiers: [getAllowListCheckNode(['txt'], ['text/plain'])],
			deferredActions: [getSaveToJcrActionNode()]
		}).then(({formId}) => {
			cy.logout();
			[NOTE, SCAN].forEach(file => {
				postDirectMultipartSubmission({formId, body: submissionWithFile('Ada', file), headers: withSameOriginHeaders()})
					.then(expectSuccessResponse);
			});
			cy.login();

			let lastRead: HeldSubmissionRecord[] = [];
			cy.waitUntil(() => readHeldSubmissions(formId).then(held => {
				lastRead = held;
				const unexpected = held.filter(submission => ![...UNDECIDED_STATES, ...DECIDED_STATES].includes(submission.state));
				if (unexpected.length > 0) {
					throw new Error(`The scheduled run left a submission outside its path: ${statesOf(held)}`);
				}
				return held.length === 2 && held.every(submission => DECIDED_STATES.includes(submission.state));
			}), {
				timeout: SCHEDULED_RUN_TIMEOUT,
				interval: 1000,
				errorMsg: () => `The scheduled run did not decide both held submissions: ${statesOf(lastRead)}`
			});

			readHeldSubmissions(formId).then(held => {
				const note = heldWithFile(held, NOTE.name);
				expect(note.state, 'state of the allowed file').to.eq('completed');
				expect(note.checks.map(check => [check.check, check.outcome, check.reason]), 'outcomes of the allowed file')
					.to.deep.equal([['allowList', 'PASS', 'allowList.allowed']]);
				expect(note.completedActions, 'actions after release that ran').to.eq(1);
				expect(note.audit.map(entry => [entry.operation, entry.user, entry.to]), 'audit of the allowed file')
					.to.deep.equal([['run', null, 'completed']]);

				const scan = heldWithFile(held, SCAN.name);
				expect(scan.state, 'state of the refused file').to.eq('rejected');
				expect(scan.decision?.reason, 'reason of the decision').to.eq('CHECK_FAILED');
				expect(scan.checks.map(check => [check.check, check.outcome, check.reason]), 'outcomes of the refused file')
					.to.deep.equal([['allowList', 'FAIL', 'allowList.extensionRefused']]);
				expect(scan.completedActions, 'actions after release that ran').to.eq(0);
				expect(scan.audit.map(entry => [entry.operation, entry.user, entry.to]), 'audit of the refused file')
					.to.deep.equal([['run', null, 'rejected']]);
			});
		});
	});
});
