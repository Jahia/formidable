import {enableModule} from '@jahia/cypress';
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
	fields,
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

/** A submission of the text field and one small PDF, as a browser posts it. */
const submissionWithAPdf = (fullName: string): string =>
	`--${BOUNDARY}\r\n`
	+ 'Content-Disposition: form-data; name="fullName"\r\n\r\n'
	+ `${fullName}\r\n`
	+ `--${BOUNDARY}\r\n`
	+ `Content-Disposition: form-data; name="${FILE_FIELD}"; filename="claim-scan.pdf"\r\n`
	+ 'Content-Type: application/pdf\r\n\r\n'
	+ `${PDF_TEXT}\r\n`
	+ `--${BOUNDARY}--\r\n`;

/** Submits as a guest, then logs root back in. */
const submitAsGuest = (formId: string, body: string): void => {
	cy.logout();
	postDirectMultipartSubmission({formId, body, headers: withSameOriginHeaders()}).then(expectSuccessResponse);
	cy.login();
};

const titleOf = (formName: string): string => `Check list ${formName}`;

/** Holds one submission on a form of these checks, runs them once, and hands back the identifier of the form. */
const holdAndRun = (formName: string, qualifiers: JahiaNode[], body: string): Cypress.Chainable<string> =>
	createPublishedLiveFormPage(formName, titleOf(formName), fields(), undefined, undefined, {
		qualifiers,
		deferredActions: [getSaveToJcrActionNode()]
	}).then(({formId}) => {
		submitAsGuest(formId, body);
		runQuarantine(formId).its('processed').should('have.length', 1);
		return cy.wrap(formId, {log: false});
	});

/** The one held submission of a form, as the API answers it. */
const theHeldSubmission = (formId: string): Cypress.Chainable<HeldSubmissionRecord> =>
	readHeldSubmissions(formId).then(held => {
		expect(held, 'held submissions of the form').to.have.length(1);
		return held[0];
	});

const byRole = (role: string, options?: Partial<Cypress.Timeoutable>) => cy.get(`[data-sel-role="${role}"]`, options);

/** The manager screen, filtered on the form, on the detail of its one held submission. */
const openDetail = (formName: string): void => {
	cy.visit(QUARANTINE_PAGE);
	byRole('quarantine-app').should('exist');
	// the other specs hold submissions on the site too: the filter of the form leaves this one
	byRole('quarantine-form-filter', {timeout: 60000}).click();
	cy.contains('[data-sel-role="quarantine-form-editor"] label', titleOf(formName)).click();
	cy.realPress('Escape');
	byRole('quarantine-row').should('have.length', 1);
	byRole('quarantine-open').click();
	byRole('quarantine-detail').should('exist');
};

/**
 * The detail of a held submission lists every check of the list of the form for each file, in its order: a check with
 * no outcome says why, so that a manager does not read a check that never ran as one the form lacks.
 */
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
			openDetail(formName);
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
			openDetail(formName);
			byRole('quarantine-file').find('[data-sel-role="quarantine-check-status"]')
				.should('have.attr', 'data-status', 'AFTER_STOP')
				.and('have.text', 'Not run: an earlier check did not pass this file');

			theHeldSubmission(formId).then(held => {
				expect(held.state).to.eq('rejected');
				expect(held.trace.map(({check, status}) => [check, status])).to.deep.eq([
					['allowedFiles', 'RECORDED'],
					['virusScan', 'AFTER_STOP']
				]);
			});
		});
	});
});
