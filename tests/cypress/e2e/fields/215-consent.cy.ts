import {getNodeByPath, publishAndWaitJobEnding} from '@jahia/cypress';
import {FORMIDABLE_TEST_SITE, getConsentNode} from '../../support/fixtures';
import {createPublishedLiveFormPage, visitEditForm, visitLiveForm} from '../../support/fixtures/forms';
import {SITE_HOME_PATH} from '../../support/constants';
import {useFormidableSite} from './support';

interface NodeByPathResponse {
	data?: {
		jcr?: {
			nodeByPath?: {uuid?: string} | null;
		} | null;
	};
}

describe('Form fields - 215 Consent (extended-inputs)', () => {
	useFormidableSite();

	it('renders the statement as a required checkbox and checks it', () => {
		createPublishedLiveFormPage(
			'consent-basic-form',
			'Consent Basic Form',
			[getConsentNode({
				name: 'gdpr',
				statement: 'I accept the terms of service',
				helpText: '<p>Why we ask for consent</p>'
			})]
		).then(({livePath, pagePath}) => {
			const form = visitLiveForm(livePath);

			form.get().find('.fmdbext-consent').as('consent').should('be.visible');

			// required defaults to true in the CND (autocreated).
			cy.get('@consent').find('input[name="gdpr"]')
				.should('have.attr', 'type', 'checkbox')
				.and('have.value', 'true')
				.and('have.attr', 'required');
			cy.get('@consent').find('.fmdb-required-indicator').should('exist');

			// A statement stored as plain text, as before it became a rich text, renders inside the label.
			cy.get('@consent').find('.fmdbext-consent-label .fmdbext-consent-statement')
				.should('have.text', 'I accept the terms of service');

			// Consent supports help text like the other fields, linked via aria-describedby.
			cy.get('@consent').find('.fmdb-form-help').should('contain.text', 'Why we ask for consent');
			cy.get('@consent').find('input[name="gdpr"]').should('have.attr', 'aria-describedby');

			cy.get('@consent').find('input[name="gdpr"]').check({force: true});
			cy.get('@consent').find('input[name="gdpr"]').should('be.checked');

			visitEditForm(pagePath);
			cy.get('.fmdbext-consent .fmdbext-consent-statement').should('have.text', 'I accept the terms of service');
			cy.get('.fmdbext-consent .fmdbext-edit-warning').should('not.exist');
		});
	});

	it('renders the links of a rich-text statement inside the label', () => {
		// The first link is a page of the site, stored as the link picker writes it:
		// the page must be live for the visitor to reach it.
		publishAndWaitJobEnding(SITE_HOME_PATH);
		const termsPage = `/cms/{mode}/{lang}/sites/${FORMIDABLE_TEST_SITE.key}/home.html`;

		createPublishedLiveFormPage(
			'consent-links-form',
			'Consent Links Form',
			[getConsentNode({
				name: 'gdpr-links',
				statement: `<p>I accept the <a href="${termsPage}">terms of use</a> and the <a href="https://www.example.com/privacy-policy">privacy policy</a>.</p>`
			})]
		).then(({livePath}) => {
			const form = visitLiveForm(livePath);

			form.get().find('.fmdbext-consent').as('consent').should('be.visible');
			cy.get('@consent').find('input[name="gdpr-links"]').as('checkbox');

			// The paragraph that wraps the rich text is gone: the label holds inline content only.
			cy.get('@consent').find('.fmdbext-consent-label p').should('not.exist');
			cy.get('@consent').find('.fmdbext-consent-label .fmdbext-consent-statement')
				.should('have.text', 'I accept the terms of use and the privacy policy.');
			// The required mark follows the statement inside the label.
			cy.get('@consent').find('.fmdbext-consent-label .fmdbext-consent-statement + .fmdb-required-indicator')
				.should('exist');

			// Both links sit inside the label and open in a new tab.
			cy.get('@consent').find('.fmdbext-consent-label a').should('have.length', 2).each($link => {
				cy.wrap($link).should('have.attr', 'target', '_blank').and('have.attr', 'rel', 'noopener noreferrer');
			});
			// The link to the page of the site is resolved, and serves the page.
			cy.get('@consent').find('.fmdbext-consent-label a').eq(0)
				.should('have.text', 'terms of use')
				.invoke('attr', 'href')
				.then(href => {
					expect(href, 'href of the page link')
						.to.match(new RegExp(`^(/cms/render/live)?(/en)?/sites/${FORMIDABLE_TEST_SITE.key}/home\\.html$`));
					cy.request({url: href, retryOnStatusCodeFailure: true}).its('status').should('eq', 200);
				});
			cy.get('@consent').find('.fmdbext-consent-label a').eq(1)
				.should('have.text', 'privacy policy').and('have.attr', 'href', 'https://www.example.com/privacy-policy');

			// The label names the checkbox, with the text of its links.
			cy.get('@checkbox').should('not.have.attr', 'aria-label');
			cy.get('@checkbox').then($checkbox => {
				const labels = ($checkbox[0] as HTMLInputElement).labels;
				expect(labels, 'labels of the checkbox').to.have.length(1);
				expect(labels?.[0].textContent).to.contain('I accept the terms of use and the privacy policy.');
			});

			// A keyboard user reaches each link with the Tab key.
			cy.get('@checkbox').focus();
			cy.realPress('Tab');
			cy.focused().should('have.text', 'terms of use');
			cy.realPress('Tab');
			cy.focused().should('have.text', 'privacy policy');

			// A click on a link follows it and does not tick the box. The link points at
			// a fragment of this page here, so the test stays on the form.
			cy.get('@consent').find('.fmdbext-consent-label a').eq(1)
				.invoke('removeAttr', 'target')
				.invoke('attr', 'href', '#privacy-link-followed')
				.realClick();
			cy.location('hash').should('eq', '#privacy-link-followed');
			cy.get('@checkbox').should('not.be.checked');

			// A click on the rest of the statement ticks the box.
			cy.get('@consent').find('.fmdbext-consent-statement').realClick({x: 4, y: 4});
			cy.get('@checkbox').should('be.checked');
		});
	});

	it('shows a plain-text statement with < and & as text', () => {
		createPublishedLiveFormPage(
			'consent-plain-text-form',
			'Consent Plain Text Form',
			[getConsentNode({
				name: 'gdpr-plain',
				statement: 'I am over 16 & I accept the <terms> of use'
			})]
		).then(({livePath}) => {
			const form = visitLiveForm(livePath);

			form.get().find('.fmdbext-consent-statement')
				.should('have.text', 'I am over 16 & I accept the <terms> of use')
				.find('*').should('not.exist');
		});
	});

	it('names the checkbox after the field, and warns in edit mode, when the statement has no text', () => {
		createPublishedLiveFormPage(
			'consent-empty-form',
			'Consent Empty Form',
			[getConsentNode({
				name: 'gdpr-empty',
				statement: '<p><strong>&nbsp;</strong></p>'
			})]
		).then(({livePath, pagePath}) => {
			const form = visitLiveForm(livePath);

			form.get().find('.fmdbext-consent').as('consent').should('be.visible');
			cy.get('@consent').find('input[name="gdpr-empty"]').should('have.attr', 'aria-label', 'gdpr-empty');
			cy.get('@consent').find('.fmdbext-consent-statement').should('not.exist');
			cy.get('@consent').find('.fmdbext-edit-warning').should('not.exist');

			visitEditForm(pagePath);
			cy.get('.fmdbext-consent .fmdbext-edit-warning').should('contain.text', 'the statement has no text');
		});
	});

	it('links to the referenced terms page in a new tab', () => {
		// The terms target must be visible to live visitors, otherwise the view
		// skips the link entirely (documented CND constraint) — publish it first.
		publishAndWaitJobEnding(SITE_HOME_PATH);

		getNodeByPath(SITE_HOME_PATH).then((response: NodeByPathResponse) => {
			const homeUuid = response.data?.jcr?.nodeByPath?.uuid;
			expect(homeUuid, `UUID of ${SITE_HOME_PATH}`).to.be.a('string').and.not.be.empty;

			createPublishedLiveFormPage(
				'consent-terms-form',
				'Consent Terms Form',
				[getConsentNode({
					name: 'gdpr-terms',
					statement: 'I accept the terms',
					termsTargetUuid: homeUuid,
					termsLinkLabel: 'Read our terms'
				})]
			).then(({livePath}) => {
				const form = visitLiveForm(livePath);

				// The terms link stays after the label, outside the statement.
				form.get().find('.fmdbext-consent-label + a.fmdbext-consent-terms-link')
					.should('contain.text', 'Read our terms')
					.and('have.attr', 'target', '_blank')
					.and('have.attr', 'href')
					.and('include', '/home.html');
			});
		});
	});
});
