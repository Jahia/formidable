import {DIRECT_SUBMIT_PATH} from '../../support/constants';
import {
	createPublishedLiveFormPage,
	getInputTextNode,
	getRefusingActionNode,
	visitLiveForm
} from '../../support/fixtures';
import {postDirectMultipartSubmission, withSameOriginHeaders} from '../security/support';
import {useFormidableSite} from '../support/useFormidableSite';

/**
 * A form action that refuses the submission and tells the visitor why (docs/architecture/form-submission-flow.md,
 * "A refusal that tells the visitor why"): the code FMDB-018, the action's status, its text above the form and, when
 * it names fields, its messages under them. The sample of formidable-test-module-samples-java reads its texts from its
 * own bundle through core's Messages, so the French text proves that lookup on a running Jahia.
 */
describe('Actions - 91 A form action refuses and tells the visitor why', () => {
	useFormidableSite();

	it('answers the text above the form only, in the visitor\'s language, with the status the action chose', () => {
		createPublishedLiveFormPage('refusal-banner-form', 'Refusal with a banner', [
			getInputTextNode({name: 'username', title: 'Username'})
		], undefined, undefined, {
			actions: [getRefusingActionNode()]
		}).then(({formId}) => {
			cy.logout();
			postDirectMultipartSubmission({
				formId,
				lang: 'fr',
				fields: {username: 'ada'},
				headers: withSameOriginHeaders()
			}).then(response => {
				expect(response.status).to.eq(429);
				expect(response.body).to.deep.equal({
					success: false,
					errorCode: 'FMDB-018',
					// HTML-escaped by the server (escapeHtml4 also encodes accented letters); the island renders it as HTML
					userMessage: 'Trop de tentatives. R&eacute;essayez dans quelques minutes.',
					actionsCompleted: 0,
					actionsTotal: 1
				});
			});
		});
	});

	it('anchors its messages under the fields the form shows, and lets a corrected value through', () => {
		createPublishedLiveFormPage('refusal-fields-form', 'Refusal with fields', [
			getInputTextNode({name: 'vatNumber', title: 'VAT number'}),
			getInputTextNode({name: 'phone', title: 'Phone'})
		], undefined, undefined, {
			actions: [getRefusingActionNode()]
		}).then(({livePath}) => {
			cy.logout();
			cy.intercept('POST', `**${DIRECT_SUBMIT_PATH}*`).as('submit');
			const form = visitLiveForm(livePath);
			form.waitUntilHydrated();

			form.getTextInput('vatNumber').get().type('BE0123456789');
			form.getTextInput('phone').get().type('0612345678');
			form.submit();

			// The answer: the text, the two fields the form declares, and nothing of the one it does not.
			cy.wait('@submit').then(({response}) => {
				expect(response?.statusCode).to.eq(422);
				expect(response?.body.errorCode).to.eq('FMDB-018');
				expect(response?.body.messages.map((message: {field: string}) => message.field)).to.deep.equal(['vatNumber', 'phone']);
			});

			// Above the form: the code, then the action's text, in place of the form's error message.
			form.getErrorMessage()
				.should('be.visible')
				.and('contain.text', 'FMDB-018: Some details were refused. Check the fields marked below.');
			form.getErrorMessage().find('.fmdb-message-code').should('have.text', 'FMDB-018');

			// Under the fields: an error that blocks, and a warning that advises.
			cy.get('[data-fmdb-node-name="vatNumber"] .fmdb-validation-error')
				.should('be.visible')
				.and('contain.text', 'This VAT number is not valid.');
			form.getTextInput('vatNumber').get().should('have.class', 'fmdb-invalid').and('be.focused');
			cy.get('[data-fmdb-node-name="phone"] .fmdb-validation-warning')
				.should('be.visible')
				.and('contain.text', 'Use the international format.');
			cy.get('[data-fmdb-node-name="phone"] .fmdb-validation-error').should('not.exist');
			form.getSubmitButton().get().should('be.disabled');

			// The field has no field action: typing a corrected value still lifts the block, and the action accepts it.
			form.getTextInput('vatNumber').get().clear().type('FR40303265045');
			cy.get('[data-fmdb-node-name="vatNumber"] .fmdb-validation-error').should('not.exist');
			form.getSubmitButton().get().should('not.be.disabled');
			form.submit();
			cy.wait('@submit').its('response.statusCode').should('equal', 200);
			form.getSuccessMessage().should('be.visible');
		});
	});
});
