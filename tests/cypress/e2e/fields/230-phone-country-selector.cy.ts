import {getNodeByPath} from '@jahia/cypress';
import {getLatestLiveFormSubmission, getPhoneNode} from '../../support/fixtures';
import {createPublishedLiveFormPage, visitLiveForm} from '../../support/fixtures/forms';
import {expectErrorResponse, expectSuccessResponse, postDirectMultipartSubmission, withSameOriginHeaders} from '../security/support';
import {useFormidableSite} from './support';

interface StoredValueResponse {
	data?: {jcr?: {nodeByPath?: {properties?: Array<{name: string; value?: string | null}>}}};
}

const SAVE_TO_JCR_ACTION = {
	name: 'storeSubmission',
	primaryNodeType: 'fmdb:save2jcrAction',
	properties: [] as Array<{name: string; value: string}>
};

// intl-tel-input and its number rules load after the island mounts.
const ITI_TIMEOUT = 15000;

/** The browser languages of the visitor, set before the page scripts read them. */
const browserLanguages = (languages: string[]) => {
	cy.on('window:before:load', win => {
		Object.defineProperty(win.navigator, 'languages', {value: languages, configurable: true});
		Object.defineProperty(win.navigator, 'language', {value: languages[0], configurable: true});
	});
};

/**
 * Opens the form and waits for the number rules: intl-tel-input then writes an example number as the placeholder of
 * a field that has none.
 */
const openForm = (livePath: string) => {
	const form = visitLiveForm(livePath);
	form.waitUntilHydrated();
	form.get().find('.fmdbext-phone .iti .fmdbext-phone-input', {timeout: ITI_TIMEOUT})
		.should('have.attr', 'placeholder').and('match', /\d/);
	return form;
};

// The phone field with its country selector (formidable#159, phase 2), on by default on a new field.
describe('Form fields - 230 Phone with a country selector (extended-inputs)', () => {
	useFormidableSite();

	let formId: string;
	let livePath: string;

	before(() => {
		cy.login();
		createPublishedLiveFormPage(
			'phone-intl-form',
			'Phone Intl Form',
			[getPhoneNode({
				name: 'phone',
				title: 'Your phone number',
				required: true,
				defaultCountry: 'CH',
				topCountries: ['DE', 'FR']
			})],
			'phone-intl-form-page',
			'Phone intl form page',
			{actions: [SAVE_TO_JCR_ACTION]}
		).then(result => {
			formId = result.formId;
			livePath = result.livePath;
		});
		cy.logout();
	});

	it('suggests the country of the browser language and shows its dial code', () => {
		browserLanguages(['fr-FR', 'en-US']);
		const form = openForm(livePath);

		form.get().find('.fmdbext-phone .iti__selected-country .iti__flag').should('have.class', 'iti__fr');
		form.get().find('.fmdbext-phone .iti__selected-dial-code').should('have.text', '+33');
		// Once the selector has started, the hidden mirror carries the value the form posts.
		form.get().find('.fmdbext-phone-input').should('not.have.attr', 'name');
		form.get().find('input[name="phone"]').should('have.attr', 'type', 'hidden');
	});

	it('suggests the author\'s default country when the browser language names none, then the top countries', () => {
		browserLanguages(['en']);
		const form = openForm(livePath);

		form.get().find('.fmdbext-phone .iti__selected-country .iti__flag').should('have.class', 'iti__ch');
		form.get().find('.fmdbext-phone .iti__selected-dial-code').should('have.text', '+41');
		form.get().find('.fmdbext-phone .iti__selected-country').click();
		form.get().find('.fmdbext-phone li.iti__country').then($items => {
			const firstThree = $items.toArray().slice(0, 3).map(item => item.dataset.iso2);
			expect(firstThree, 'suggested country, then the top countries').to.deep.equal(['ch', 'de', 'fr']);
		});
	});

	it('moves to the first country starting with a letter typed in the open list, and changes the dial code on a pick', () => {
		browserLanguages(['fr-FR']);
		const form = openForm(livePath);

		form.get().find('.fmdbext-phone .iti__selected-country').click().trigger('keydown', {key: 'j'});
		form.get().find('.fmdbext-phone li.iti__country.iti__highlight').should('have.attr', 'data-iso2', 'jm');

		form.get().find('.fmdbext-phone li.iti__country[data-iso2="de"]').click();
		form.get().find('.fmdbext-phone .iti__selected-dial-code').should('have.text', '+49');
	});

	it('keeps digits only, drops the trunk prefix, formats the number with the spaces of its country and stores it in E.164', () => {
		browserLanguages(['fr-FR']);
		const form = openForm(livePath);

		// The dial code shows beside the flag, so the trunk prefix 0 the visitor types goes.
		form.get().find('.fmdbext-phone-input').type('06a12-34 56b78');
		form.get().find('.fmdbext-phone-input').should('have.value', '6 12 34 56 78');
		form.get().find('input[name="phone"]').should('have.value', '+33612345678');
		form.submit();
		form.waitForSubmit();

		getLatestLiveFormSubmission('phone-intl-form').then(({path}) => {
			getNodeByPath(`${path}/data`, ['phone'], '', [], 'LIVE')
				.then((response: StoredValueResponse) => {
					const stored = response.data?.jcr?.nodeByPath?.properties?.find(p => p.name === 'phone');
					expect(stored?.value).to.eq('+33612345678');
				});
		});
	});

	it('switches the flag when the browser fills in a number with its dial code', () => {
		browserLanguages(['fr-FR']);
		const form = openForm(livePath);

		// An autofill writes the whole value at once, then fires an input event.
		form.get().find('.fmdbext-phone-input').invoke('val', '+49 89 123456789').trigger('input');
		form.get().find('.fmdbext-phone .iti__selected-country .iti__flag').should('have.class', 'iti__de');
		form.get().find('input[name="phone"]').should('have.value', '+4989123456789');
	});

	it('refuses a number that is not valid for its country and submits nothing', () => {
		browserLanguages(['fr-FR']);
		const form = openForm(livePath);

		form.get().find('.fmdbext-phone-input').type('0612');
		form.submit();

		form.get().find('.fmdbext-phone .fmdb-validation-error').should('be.visible')
			.and('have.text', 'Enter a valid phone number for the selected country.');
		form.getMessage().should('not.exist');
	});

	it('stays the plain phone field and posts the typed number when the selector cannot load', () => {
		cy.intercept('GET', /\/formidable-extended-inputs\/dist\/assets\/intlTelInput-[^/]+\.js$/, {statusCode: 404});
		const form = visitLiveForm(livePath);
		form.waitUntilHydrated();

		form.get().find('.fmdbext-phone .iti').should('not.exist');
		form.get().find('.fmdbext-phone-input').should('have.attr', 'name', 'phone').type('+33 6 12 34 56 78');
		form.submit();
		form.waitForSubmit();

		getLatestLiveFormSubmission('phone-intl-form').then(({path}) => {
			getNodeByPath(`${path}/data`, ['phone'], '', [], 'LIVE')
				.then((response: StoredValueResponse) => {
					const stored = response.data?.jcr?.nodeByPath?.properties?.find(p => p.name === 'phone');
					expect(stored?.value).to.eq('+33 6 12 34 56 78');
				});
		});
	});

	it('keeps the server check on the pattern of the stored number', () => {
		cy.logout();
		postDirectMultipartSubmission({
			formId,
			fields: {phone: 'call me'},
			headers: withSameOriginHeaders()
		}).then(response => expectErrorResponse(response, 400, 'FMDB-010'));
		postDirectMultipartSubmission({
			formId,
			fields: {phone: '+33612345678'},
			headers: withSameOriginHeaders()
		}).then(expectSuccessResponse);
	});

	it('lists only the allowed countries and refuses a number of another one', () => {
		cy.login();
		createPublishedLiveFormPage(
			'phone-allowed-form',
			'Phone Allowed Form',
			[getPhoneNode({name: 'phone', title: 'Swiss or French phone', defaultCountry: 'FR', allowedCountries: ['CH', 'FR']})],
			'phone-allowed-form-page',
			'Phone allowed form page'
		).then(result => {
			cy.logout();
			browserLanguages(['en-US']);
			const form = openForm(result.livePath);

			// The browser language names a country off the list: the default country is suggested.
			form.get().find('.fmdbext-phone .iti__selected-country .iti__flag').should('have.class', 'iti__fr');
			form.get().find('.fmdbext-phone li.iti__country').then($items => {
				expect($items.toArray().map(item => item.dataset.iso2).sort()).to.deep.equal(['ch', 'fr']);
			});

			form.get().find('.fmdbext-phone-input').invoke('val', '+49 89 123456789').trigger('input');
			form.submit();
			form.get().find('.fmdbext-phone .fmdb-validation-error').should('be.visible');
			form.getMessage().should('not.exist');
		});
	});
});
