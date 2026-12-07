import {deleteNode, enableModule} from '@jahia/cypress';
import {
	FORMIDABLE_TEST_SITE,
	QUARANTINE_MODULE_ID,
	createPublishedLiveFormPage,
	getAllowListCheckNode,
	getRemoteStubCheckNode,
	getSaveToJcrActionNode,
	type JahiaNode
} from '../../support/fixtures';
import {expectSuccessResponse, postDirectMultipartSubmission, withSameOriginHeaders} from '../security/support';
import {useFormidableSite} from '../support/useFormidableSite';
import {
	FILE_FIELD,
	FILE_TEXT,
	HeldSubmissionRecord,
	STUB_FILE,
	fields,
	operateHeldSubmission,
	readHeldSubmissions,
	runQuarantine,
	setUploadsRequireQuarantine,
	submissionWithText
} from './support';

const SITE = FORMIDABLE_TEST_SITE.key;
const QUARANTINE_PAGE = `/jahia/jcontent/${SITE}/en/apps/formidableQuarantine`;
const BOUNDARY = '----FormidableCypressBoundary';
/** A PDF by its first bytes, which Tika reads: the stub check applies to text/plain files alone. */
const PDF_TEXT = '%PDF-1.4\n%A claim scan the stub does not read.\n%%EOF';

const submissionWithAPdf = (fullName: string): string =>
	`--${BOUNDARY}\r\n`
	+ 'Content-Disposition: form-data; name="fullName"\r\n\r\n'
	+ `${fullName}\r\n`
	+ `--${BOUNDARY}\r\n`
	+ `Content-Disposition: form-data; name="${FILE_FIELD}"; filename="claim-scan.pdf"\r\n`
	+ 'Content-Type: application/pdf\r\n\r\n'
	+ `${PDF_TEXT}\r\n`
	+ `--${BOUNDARY}--\r\n`;

const submitAsGuest = (formId: string, body: string): void => {
	cy.logout();
	postDirectMultipartSubmission({formId, body, headers: withSameOriginHeaders()}).then(expectSuccessResponse);
	cy.login();
};

const titleOf = (formName: string): string => `Check list ${formName}`;

const holdAndRun = (formName: string, qualifiers: JahiaNode[], body: string): Cypress.Chainable<string> =>
	createPublishedLiveFormPage(formName, titleOf(formName), fields(), undefined, undefined, {
		qualifiers,
		deferredActions: [getSaveToJcrActionNode()]
	}).then(({formId}) => {
		submitAsGuest(formId, body);
		runQuarantine(formId).its('processed').should('have.length', 1);
		return cy.wrap(formId, {log: false});
	});

const theHeldSubmission = (formId: string): Cypress.Chainable<HeldSubmissionRecord> =>
	readHeldSubmissions(formId).then(held => {
		expect(held, 'held submissions of the form').to.have.length(1);
		return held[0];
	});

const byRole = (role: string, options?: Partial<Cypress.Timeoutable>) => cy.get(`[data-sel-role="${role}"]`, options);

// a deleted form has no title: the filter names it by its id
const openDetail = (formLabel: string, checksListed = true): void => {
	cy.visit(QUARANTINE_PAGE);
	byRole('quarantine-app').should('exist');
	// the other specs hold submissions on the site too: the filter of the form leaves this one
	byRole('quarantine-form-filter', {timeout: 60000}).click();
	cy.contains('[data-sel-role="quarantine-form-editor"] label', formLabel).click();
	cy.realPress('Escape');
	byRole('quarantine-row').should('have.length', 1);
	byRole('quarantine-open').click();
	byRole('quarantine-detail').should('exist');
	byRole('quarantine-checks-not-listed').should(checksListed ? 'not.exist' : 'exist');
};

describe('Quarantine - 100 Every check of the list in the detail', () => {
	useFormidableSite();

	before(() => {
		cy.login();
		enableModule(QUARANTINE_MODULE_ID, SITE);
		setUploadsRequireQuarantine(false);
	});

	it('names a check that does not apply to the file, before the check that refused it', () => {
		const formName = 'check-list-not-applicable';
		// the list of the report: a scanner first, which does not read this type, then the allow-list, which refuses it
		holdAndRun(formName, [getRemoteStubCheckNode('virusScan'), getAllowListCheckNode(['txt'], ['text/plain'], 'allowedFiles')],
			submissionWithAPdf('Ada')).then(formId => {
			openDetail(titleOf(formName));
			byRole('quarantine-file').within(() => {
				cy.get('tbody tr').should('have.length', 2);
				cy.get('tbody tr').eq(0).should('contain.text', 'virusScan')
					.find('[data-sel-role="quarantine-check-status"]')
					.should('have.attr', 'data-status', 'NOT_APPLICABLE')
					.and('have.text', 'Does not apply to this file');
				cy.get('tbody tr').eq(1).should('contain.text', 'allowedFiles')
					.find('[data-sel-role="quarantine-verdict"]').should('have.attr', 'data-verdict', 'FAIL');
			});

			theHeldSubmission(formId).then(held => {
				expect(held.state).to.eq('rejected');
				expect(held.trace.map(({check, status}) => [check, status])).to.deep.eq([
					['virusScan', 'NOT_APPLICABLE'],
					['allowedFiles', 'RECORDED']
				]);
				expect(held.checks.map(check => [check.check, check.outcome]), 'the outcomes alone')
					.to.deep.eq([['allowedFiles', 'FAIL']]);
			});
		});
	});

	it('says that a check after a refusal did not run, and why', () => {
		const formName = 'check-list-after-stop';
		holdAndRun(formName, [getAllowListCheckNode(['pdf'], ['application/pdf'], 'allowedFiles'), getRemoteStubCheckNode('virusScan')],
			submissionWithText('Ada', FILE_TEXT)).then(formId => {
			openDetail(titleOf(formName));
			byRole('quarantine-file').find('[data-sel-role="quarantine-check-status"]')
				.should('have.attr', 'data-status', 'AFTER_STOP')
				.and('have.text', 'Not run: an earlier check has not passed this file');

			theHeldSubmission(formId).then(held => {
				expect(held.state).to.eq('rejected');
				expect(held.trace.map(({check, status}) => [check, status])).to.deep.eq([
					['allowedFiles', 'RECORDED'],
					['virusScan', 'AFTER_STOP']
				]);
			});
		});
	});

	it('says that the check of a retried submission waits for the next run, although the submission keeps its decision', () => {
		const formName = 'check-list-retried';
		holdAndRun(formName, [getRemoteStubCheckNode('virusScan')], submissionWithText('Ada', STUB_FILE.inconclusive))
			.then(formId => {
				theHeldSubmission(formId).then(held => {
					expect(held.state).to.eq('needsReview');
					expect(held.decision, 'the decision of the run').to.not.eq(null);
					operateHeldSubmission(held.path, 'retry').its('body.state').should('eq', 'checking');
				});
				openDetail(titleOf(formName));
				byRole('quarantine-file').find('[data-sel-role="quarantine-check-status"]')
					.should('have.attr', 'data-status', 'WAITING')
					.and('have.text', 'Not run yet');

				theHeldSubmission(formId).then(held => {
					expect(held.decision, 'the decision kept by the retry').to.not.eq(null);
					expect(held.trace.map(({check, status}) => [check, status])).to.deep.eq([['virusScan', 'WAITING']]);
				});
			});
	});

	it('says that the list of checks is not available once the form is deleted, and shows the recorded verdicts', () => {
		const formName = 'check-list-deleted-form';
		createPublishedLiveFormPage(formName, titleOf(formName), fields(), undefined, undefined, {
			qualifiers: [getAllowListCheckNode(['pdf'], ['application/pdf'], 'allowedFiles'), getRemoteStubCheckNode('virusScan')],
			deferredActions: [getSaveToJcrActionNode()]
		}).then(({formId, formPath}) => {
			submitAsGuest(formId, submissionWithText('Ada', FILE_TEXT));
			runQuarantine(formId).its('processed').should('have.length', 1);
			deleteNode(formPath, 'LIVE');
			deleteNode(formPath);

			openDetail(formId, false);
			byRole('quarantine-checks-not-listed')
				.should('contain.text', 'The list of checks of the form is not available');
			byRole('quarantine-file').within(() => {
				cy.get('tbody tr').should('have.length', 1).and('contain.text', 'allowedFiles')
					.find('[data-sel-role="quarantine-verdict"]').should('have.attr', 'data-verdict', 'FAIL');
			});
		});
	});
});
