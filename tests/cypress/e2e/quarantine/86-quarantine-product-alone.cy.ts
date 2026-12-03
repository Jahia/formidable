import {enableModule} from '@jahia/cypress';
import {FORMIDABLE_TEST_SITE, QUARANTINE_MODULE_ID, createPublishedLiveFormPage, getAllowListCheckNode, getSaveToJcrActionNode} from '../../support/fixtures';
import {expectSuccessResponse, postDirectMultipartSubmission, withSameOriginHeaders} from '../security/support';
import {useFormidableSite} from '../support/useFormidableSite';
import {FILE_FIELD, HeldSubmissionRecord, fields, quarantineGraphql, readHeldSubmissions, setQuarantineRunPeriod, setUploadsRequireQuarantine} from './support';

/** The product module: the hold, the run, the GraphQL API and the allow-list check, with no check module of the tests. */
const PRODUCT_MODULE_ID = 'formidable-quarantine';
/** The period of the scheduled run while this spec runs, in seconds. */
const SHORT_PERIOD_SECONDS = 2;
/** How long the spec waits for the scheduled run: the edit of the configuration, then a few periods. */
const SCHEDULED_RUN_TIMEOUT = 60000;

const BOUNDARY = '----FormidableProductAloneBoundary';

/** A submission of the text field and one file of that name, type and text, as a browser posts it. */
const submissionOfFile = (fileName: string, mimeType: string, text: string): string =>
	`--${BOUNDARY}\r\n`
	+ 'Content-Disposition: form-data; name="fullName"\r\n\r\n'
	+ 'Ada\r\n'
	+ `--${BOUNDARY}\r\n`
	+ `Content-Disposition: form-data; name="${FILE_FIELD}"; filename="${fileName}"\r\n`
	+ `Content-Type: ${mimeType}\r\n\r\n`
	+ `${text}\r\n`
	+ `--${BOUNDARY}--\r\n`;

const NOTE = {name: 'note.txt', mimeType: 'text/plain', text: 'A plain text note.'};
const SCAN = {name: 'scan.pdf', mimeType: 'application/pdf', text: '%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n'};

/** The modules enabled on the test site, as root reads them. */
const installedModules = (): Cypress.Chainable<string[]> =>
	quarantineGraphql<{jcr: {nodeByPath: {property: {values: string[]} | null} | null}}>(
		'query($path: String!) { jcr { nodeByPath(path: $path) { property(name: "j:installedModules") { values } } } }',
		{path: `/sites/${FORMIDABLE_TEST_SITE.key}`}
	).then(response => response.body.data?.jcr?.nodeByPath?.property?.values ?? []);

/** The held submission of the form whose one file has that name. */
const heldWithFile = (held: HeldSubmissionRecord[], fileName: string): HeldSubmissionRecord => {
	const found = held.filter(submission => submission.items.some(item => item.fileName === fileName));
	expect(found, `held submissions with ${fileName}`).to.have.length(1);
	return found[0];
};

/**
 * The product alone (quarantine plan, acceptance §6 row 1): a site with formidable-quarantine and none of the
 * quarantine test module, a form whose only check is the allow-list check that ships with the product, and the
 * scheduled run as the only run. No "run now" is called: the spec reads the state as root through the GraphQL API of
 * the product. The samples module stays on the site, as on every test site; its hold claims only a form whose list
 * holds a sample check, so the hold of formidable-quarantine owns this form.
 *
 * Control scenario: set SHORT_PERIOD_SECONDS to 0, so that the scheduled run stays off, and run this spec: Q64 fails
 * on the bound of the wait, both submissions still `held`.
 */
describe('Quarantine - 86 The product alone holds, checks on schedule and releases or rejects', () => {
	useFormidableSite();

	before(() => {
		enableModule(PRODUCT_MODULE_ID, FORMIDABLE_TEST_SITE.key);
		setUploadsRequireQuarantine(false);
		// no wait for the scheduler here: the control build schedules nothing, and Q64 must fail on its assertion
		setQuarantineRunPeriod(SHORT_PERIOD_SECONDS, false);
	});

	after(() => {
		// the afterEach of useFormidableSite logged out
		cy.login();
		// waits until the scheduler holds no run, so that no scheduled call touches the submissions of the next spec
		setQuarantineRunPeriod(0);
	});

	it('Q64: the scheduled run releases an allowed file and rejects another, with the allow-list check alone', () => {
		installedModules().then(modules => {
			expect(modules, 'modules of the site').to.include(PRODUCT_MODULE_ID);
			expect(modules, 'modules of the site').not.to.include(QUARANTINE_MODULE_ID);
		});

		createPublishedLiveFormPage('quarantine-product-alone-form', 'Quarantine product alone form', fields(), undefined, undefined, {
			qualifiers: [getAllowListCheckNode(['txt'], ['text/plain'])],
			deferredActions: [getSaveToJcrActionNode()]
		}).then(({formId}) => {
			cy.logout();
			[NOTE, SCAN].forEach(file => {
				postDirectMultipartSubmission({formId, body: submissionOfFile(file.name, file.mimeType, file.text), headers: withSameOriginHeaders()})
					.then(expectSuccessResponse);
			});
			cy.login();

			cy.waitUntil(() => readHeldSubmissions(formId).then(held => held.length === 2
				&& held.every(submission => ['completed', 'rejected'].includes(submission.state))), {
				timeout: SCHEDULED_RUN_TIMEOUT,
				interval: 1000,
				errorMsg: 'The scheduled run did not decide both held submissions'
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
