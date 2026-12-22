import {enableModule} from '@jahia/cypress';
import {CONTENT_PATH} from '../../support/constants';
import {
	FORMIDABLE_TEST_SITE,
	QUARANTINE_MODULE_ID,
	createFormNode,
	createPublishedLiveFormPage,
	getAllowListCheckNode,
	getLatestLiveSubmissionValues,
	getSaveToJcrActionNode
} from '../../support/fixtures';
import {expectSuccessResponse, postDirectMultipartSubmission, withSameOriginHeaders} from '../security/support';
import {useFormidableSite} from '../support/useFormidableSite';
import {
	FILE_TEXT,
	HeldSubmissionRecord,
	fields,
	quarantineGraphql,
	readHeldSubmissions,
	runQuarantine,
	setUploadsRequireQuarantine,
	submissionWithText
} from './support';

/** What the file of submissionWithText is: claim-note.txt, posted as text/plain. */
const TEXT_FILE = {extensions: ['txt'], mimeTypes: ['text/plain']};

/** Submits the text file to the form as a guest, and expects the submission to be accepted. */
const submitAsGuest = (formId: string): void => {
	cy.logout();
	postDirectMultipartSubmission({formId, body: submissionWithText('Ada', FILE_TEXT), headers: withSameOriginHeaders()})
		.then(response => {
			expectSuccessResponse(response);
			cy.login();
		});
};

/** The one held submission of a form. */
const theHeldSubmission = (formId: string): Cypress.Chainable<HeldSubmissionRecord> =>
	readHeldSubmissions(formId).then(held => {
		expect(held, 'held submissions of the form').to.have.length(1);
		return held[0];
	});

/** Runs the checks of the form once, and expects the run to have processed its one submission into that state. */
const runOnce = (formId: string, state: HeldSubmissionRecord['state']): void => {
	runQuarantine(formId).then(report => {
		expect(report.processed, 'submissions processed by the run').to.have.length(1);
		expect(report.processed[0].error, 'error of the run').to.eq(null);
		expect(report.processed[0].state, 'state after the run').to.eq(state);
	});
};

/** Holds a submission of the text file on a form whose only check is the allow-list, and runs the checks once. */
const holdAndRun = (formName: string, extensions: string[], mimeTypes: string[],
	state: HeldSubmissionRecord['state']): Cypress.Chainable<HeldSubmissionRecord> =>
	createPublishedLiveFormPage(formName, `Allow-list ${formName}`, fields(), undefined, undefined, {
		qualifiers: [getAllowListCheckNode(extensions, mimeTypes)],
		deferredActions: [getSaveToJcrActionNode()]
	}).then(({formId}) => {
		submitAsGuest(formId);
		runOnce(formId, state);
		return theHeldSubmission(formId);
	});

const ALONE_WARNING = 'Passes a file only when both its extension and its MIME type are on the lists, and fails it otherwise. '
	+ 'On a fail, the quarantine policy of the form decides: reject the submission, the default, or delete the files and release the values. '
	+ 'It reads the name and the type of the file, never its content: an allowed file is not scanned. Put a scanner after this check.';

type EditFormAnswer = {forms: {editForm: {sections: Array<{fieldSets: Array<{name: string; description: string | null}>}>}}};

const editorDescriptionOf = (path: string, fieldSetName: string): Cypress.Chainable<string | null | undefined> =>
	quarantineGraphql<EditFormAnswer>(
		'query($path: String!) { forms { editForm(uuidOrPath: $path, uiLocale: "en", locale: "en") { sections { fieldSets { name description } } } } }',
		{path}
	).then(response => {
		expect(response.body.errors, 'errors of the query').to.equal(undefined);
		const fieldSets = (response.body.data?.forms.editForm.sections ?? []).flatMap(section => section.fieldSets);
		return fieldSets.find(fieldSet => fieldSet.name === fieldSetName)?.description;
	});

/**
 * The allow-list check of formidable-quarantine (fmdbq:allowListCheck), alone in the "Checks" list of a form, on a
 * site with the module. The check reads the name and the MIME type of the file, never a byte: an allowed type is
 * released at the first run, a refused one is rejected, or released without its file under the policy
 * onFail=releaseValues of the form. The spec starts the run through "run now" of the quarantine
 * test module, and reads the held submission through the GraphQL API, as root.
 */
describe('Quarantine - 93 The allow-list check releases an allowed type and rejects any other', () => {
	useFormidableSite();

	before(() => {
		enableModule(QUARANTINE_MODULE_ID, FORMIDABLE_TEST_SITE.key);
		setUploadsRequireQuarantine(false);
	});

	it('a file whose extension and MIME type are both listed is released after run now', () => {
		holdAndRun('allow-list-allowed-form', TEXT_FILE.extensions, TEXT_FILE.mimeTypes, 'completed').then(held => {
			expect(held.checks.map(check => [check.check, check.outcome, check.reason]), 'outcomes')
				.to.deep.equal([['allowList', 'PASS', 'allowList.allowed']]);
			expect(held.decision, 'decision').to.eq(null);
			expect(held.completedActions, 'actions after release that ran').to.eq(1);
			expect(held.items[0].binaryPresent, 'bytes of the item').to.eq(false);
		});
	});

	it('a file whose extension is not listed is rejected with CHECK_FAILED', () => {
		holdAndRun('allow-list-extension-form', ['pdf'], TEXT_FILE.mimeTypes, 'rejected').then(held => {
			expect(held.decision?.reason, 'reason of the decision').to.eq('CHECK_FAILED');
			expect(held.decision?.check, 'check of the decision').to.eq('allowList');
			expect(held.checks.map(check => [check.check, check.outcome, check.reason]), 'outcomes')
				.to.deep.equal([['allowList', 'FAIL', 'allowList.extensionRefused']]);
			expect(held.completedActions, 'actions after release that ran').to.eq(0);
			expect(held.items[0].binaryPresent, 'bytes of the item').to.eq(false);
		});
	});

	it('a file whose MIME type is not listed is rejected, even with a listed extension', () => {
		holdAndRun('allow-list-type-form', TEXT_FILE.extensions, ['application/pdf'], 'rejected').then(held => {
			expect(held.decision?.reason, 'reason of the decision').to.eq('CHECK_FAILED');
			expect(held.checks.map(check => [check.check, check.outcome, check.reason]), 'outcomes')
				.to.deep.equal([['allowList', 'FAIL', 'allowList.mimeTypeRefused']]);
		});
	});

	it('a refused file under the policy releaseValues is deleted, and the values are released alone', () => {
		const formName = 'allow-list-release-values-form';
		createPublishedLiveFormPage(formName, `Allow-list ${formName}`, fields(), undefined, undefined, {
			mixins: ['fmdbqmix:quarantinePolicy'],
			properties: [{name: 'onFail', value: 'releaseValues'}],
			qualifiers: [getAllowListCheckNode(['pdf'], TEXT_FILE.mimeTypes)],
			deferredActions: [getSaveToJcrActionNode()]
		}).then(({formId}) => {
			submitAsGuest(formId);
			runOnce(formId, 'completed');
			theHeldSubmission(formId).then(held => {
				expect(held.decision?.reason, 'the decision keeps the failed verdict').to.eq('CHECK_FAILED');
				expect(held.checks.map(check => [check.check, check.outcome, check.reason]), 'outcomes')
					.to.deep.equal([['allowList', 'FAIL', 'allowList.extensionRefused']]);
				expect(held.items[0].binaryPresent, 'bytes of the item').to.eq(false);
				expect(held.valuesPresent, 'held values').to.eq(false);
				expect(held.completedActions, 'actions after release that ran').to.eq(1);
			});
			getLatestLiveSubmissionValues(formName).its('fullName').should('eq', 'Ada');
		});
	});

	it('warns the author in Content Editor that the check alone scans nothing', () => {
		createFormNode('allow-list-editor-form', 'Allow-list editor form', fields(), {
			qualifiers: [getAllowListCheckNode(TEXT_FILE.extensions, TEXT_FILE.mimeTypes)],
			deferredActions: [getSaveToJcrActionNode()]
		});
		editorDescriptionOf(`${CONTENT_PATH}/allow-list-editor-form/qualifiers/allowList`, 'fmdbq:allowListCheck')
			.should('eq', ALONE_WARNING);
	});
});
