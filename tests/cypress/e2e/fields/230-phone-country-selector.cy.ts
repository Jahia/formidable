import {copyNode, getNodeByPath} from '@jahia/cypress';
import gql from 'graphql-tag';
import {DIRECT_SUBMIT_PATH} from '../../support/constants';
import {FORMIDABLE_TEST_SITE, getLatestLiveFormSubmission, getPhoneNode} from '../../support/fixtures';
import {createFormNode, createPublishedLiveFormPage, visitLiveForm} from '../../support/fixtures/forms';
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

const RESET_BUTTON = {name: 'showResetBtn', value: 'true', type: 'BOOLEAN' as const};

// intl-tel-input and its number rules load after the island mounts.
const ITI_TIMEOUT = 15000;

const CHUNK = (name: string) => new RegExp(`/formidable-extended-inputs/dist/assets/${name}-[^/]+\\.js$`);

/** Chrome keeps a module of an earlier visit in its memory cache, where no intercept reaches it. */
const refetchAssets = () => cy.wrap(Cypress.automation('remote:debugger:protocol', {command: 'Network.clearBrowserCache'}));

const NEW_FIELD_DEFAULTS = gql`
	query newPhoneField($parent: String!) {
		forms {
			createForm(uiLocale: "en", locale: "en", primaryNodeType: "fmdbext:phone", uuidOrPath: $parent) {
				sections {
					fieldSets {
						fields {
							name
							defaultValues {
								string
							}
						}
					}
				}
			}
		}
	}
`;

interface NewFieldResponse {
	data?: {forms?: {createForm?: {sections: Array<{fieldSets: Array<{fields: Array<{name: string; defaultValues?: Array<{string: string}>}>}>}>}}};
}

/** The browser languages of the visitor, set before the page scripts read them. */
const browserLanguages = (languages: string[]) => {
	cy.on('window:before:load', win => {
		Object.defineProperty(win.navigator, 'languages', {value: languages, configurable: true});
		Object.defineProperty(win.navigator, 'language', {value: languages[0], configurable: true});
	});
};

/** Opens the form and waits until intl-tel-input writes an example number as the placeholder of the first field. */
const openForm = (livePath: string, lang = 'en') => {
	const form = visitLiveForm(livePath, lang);
	form.waitUntilHydrated();
	form.get().find('.fmdbext-phone .fmdbext-phone-control .iti .fmdbext-phone-input', {timeout: ITI_TIMEOUT})
		.should('have.attr', 'placeholder').and('match', /\d/);
	return form;
};

const storedValue = (formName: string) => getLatestLiveFormSubmission(formName).then(({path}) =>
	getNodeByPath(`${path}/data`, ['phone'], '', [], 'LIVE')
		.then((response: StoredValueResponse) => response.data?.jcr?.nodeByPath?.properties?.find(p => p.name === 'phone')?.value));

/** What a prefill script does to a field whose named control is the island's mirror. */
const prefill = (name: string, value: string, then?: 'readOnly' | 'hidden') => {
	cy.get(`input[type="hidden"][name="${name}"]`).then($mirror => {
		$mirror[0].dispatchEvent(new CustomEvent('formidable:prefill', {bubbles: true, detail: {value, then}}));
	});
};

const wrapperOf = (name: string) => cy.get(`[data-fmdb-node-name="${name}"]`);

const field = (name: string) => wrapperOf(name).find('.fmdbext-phone-input');

// The phone field with its country selector (formidable#159, phase 2).
describe('Form fields - 230 Phone with a country selector (extended-inputs)', () => {
	useFormidableSite();

	let formId: string;
	let livePath: string;
	let resetLivePath: string;

	before(() => {
		cy.login();
		createPublishedLiveFormPage(
			'phone-intl-form',
			'Phone Intl Form',
			[getPhoneNode({
				name: 'phone',
				title: 'Your phone number',
				required: true,
				countrySelector: true,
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
		createPublishedLiveFormPage(
			'phone-reset-form',
			'Phone Reset Form',
			[
				getPhoneNode({name: 'phone', title: 'Phone', countrySelector: true, defaultCountry: 'CH', defaultValue: '079 123 45 67'}),
				getPhoneNode({name: 'other', title: 'Other phone', countrySelector: true}),
				getPhoneNode({name: 'strict', title: 'Strict phone', countrySelector: true, pattern: '\\+[0-9]{8,15}', minLength: 8, maxLength: 12}),
				getPhoneNode({name: 'plus', title: 'Phone with an international default', countrySelector: true, defaultCountry: 'CH', defaultValue: '+41 79 123 45 67'})
			],
			'phone-reset-form-page',
			'Phone reset form page',
			{
				properties: [RESET_BUTTON],
				pageProperties: [{name: 'jcr:title', value: 'Formulaire téléphone', language: 'fr'}],
				publishLanguages: ['en', 'fr']
			}
		).then(result => {
			resetLivePath = result.livePath;
		});
		cy.logout();
	});

	it('proposes the country selector on a new field, and gives a copy of a field saved before it no value', () => {
		const parent = `/sites/${FORMIDABLE_TEST_SITE.key}/contents`;
		cy.apollo({query: NEW_FIELD_DEFAULTS, variables: {parent}})
			.then((response: NewFieldResponse) => {
				const fields = response.data?.forms?.createForm?.sections.flatMap(s => s.fieldSets.flatMap(f => f.fields)) ?? [];
				expect(fields.find(f => f.name === 'countrySelector')?.defaultValues?.map(v => v.string)).to.deep.equal(['true']);
			});

		// No countrySelector value, as a field saved before the country selector.
		createFormNode('phone-legacy-form', 'Phone Legacy Form', [getPhoneNode({name: 'phone', title: 'Phone'})]).then(() => {
			copyNode(`${parent}/phone-legacy-form`, parent, 'phone-legacy-form-copy');
		});
		getNodeByPath(`${parent}/phone-legacy-form-copy/fields/phone`, ['countrySelector']).then((response: StoredValueResponse) => {
			const copy = response.data?.jcr?.nodeByPath;
			expect(copy, 'the copy').to.exist;
			expect(copy?.properties, 'countrySelector of the copy').to.be.empty;
		});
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
		form.get().find('[name="phone"]').should('have.length', 1);
		form.submit();
		form.waitForSubmit();

		storedValue('phone-intl-form').should('eq', '+33612345678');
	});

	it('switches the flag when the browser fills in a number with its dial code', () => {
		browserLanguages(['fr-FR']);
		const form = openForm(livePath);

		// An autofill writes the whole value at once, then fires an input event.
		form.get().find('.fmdbext-phone-input').invoke('val', '+49 89 123456789').trigger('input');
		form.get().find('.fmdbext-phone .iti__selected-country .iti__flag').should('have.class', 'iti__de');
		form.get().find('input[name="phone"]').should('have.value', '+4989123456789');
	});

	it('keeps the digits and the leading + of a pasted number, and switches the flag to its dial code', () => {
		browserLanguages(['fr-FR']);
		const form = openForm(livePath);

		// The browser fires paste, then, unless a listener cancels it, inserts the text and fires an input event.
		// The number is longer than any French number, the suggested country.
		form.get().find('.fmdbext-phone-input').then($input => {
			const input = $input[0] as HTMLInputElement;
			const win = input.ownerDocument.defaultView as Window & typeof globalThis;
			const pasted = '+49 (89) 123-456789x';
			const clipboardData = new win.DataTransfer();
			clipboardData.setData('text', pasted);
			input.focus();
			if (input.dispatchEvent(new win.ClipboardEvent('paste', {bubbles: true, cancelable: true, clipboardData}))) {
				input.value = pasted;
				input.dispatchEvent(new win.InputEvent('input', {bubbles: true, inputType: 'insertFromPaste'}));
			}
		});
		form.get().find('.fmdbext-phone .iti__selected-country .iti__flag').should('have.class', 'iti__de');
		form.get().find('.fmdbext-phone-input').invoke('val').should('match', /^[0-9 ]+$/);
		form.get().find('input[name="phone"]').should('have.value', '+4989123456789');
	});

	it('refuses a number too short for its country that the pattern accepts, and submits nothing', () => {
		browserLanguages(['fr-FR']);
		cy.intercept('POST', `**${DIRECT_SUBMIT_PATH}*`, () => {
			throw new Error('The form posted a number that the field refuses');
		}).as('submit');
		const form = openForm(livePath);

		form.get().find('.fmdbext-phone-input').type('0612345');
		form.get().find('.fmdbext-phone-input').should('have.value', '6 12 34 5');
		form.submit();

		form.get().find('.fmdbext-phone .fmdb-validation-error').should('be.visible')
			.and('have.text', 'Enter a valid phone number for the selected country.');
		cy.get('@submit.all').should('have.length', 0);
	});

	['intlTelInput', 'utils'].forEach(chunk => {
		it(`stays the plain phone field, with its pattern, and posts the typed number when ${chunk} cannot load`, () => {
			refetchAssets();
			cy.intercept('GET', CHUNK(chunk), {statusCode: 404}).as('chunk');
			const form = visitLiveForm(livePath);
			form.waitUntilHydrated();
			cy.wait('@chunk');

			form.get().find('.fmdbext-phone .iti').should('not.exist');
			form.get().find('.fmdbext-phone-input').should('have.attr', 'name', 'phone')
				.and('have.attr', 'pattern');
			form.get().find('.fmdbext-phone-input').type('+33 6 12 34 56 78');
			form.submit();
			form.waitForSubmit();

			storedValue('phone-intl-form').should('eq', '+33 6 12 34 56 78');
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

	it('lists only the allowed countries and refuses a number of another one, a regionless one included', () => {
		cy.login();
		createPublishedLiveFormPage(
			'phone-allowed-form',
			'Phone Allowed Form',
			[getPhoneNode({
				name: 'phone',
				title: 'Swiss or French phone',
				countrySelector: true,
				defaultCountry: 'FR',
				allowedCountries: ['CH', 'FR']
			})],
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

			// +800 belongs to no country, so libphonenumber finds it valid with no country selected.
			form.get().find('.fmdbext-phone-input').invoke('val', '+800 1234 5678').trigger('input');
			form.get().find('input[name="phone"]').should('have.value', '+80012345678');
			form.submit();
			form.get().find('.fmdbext-phone .fmdb-validation-error').should('be.visible');

			form.get().find('.fmdbext-phone-input').invoke('val', '+49 89 123456789').trigger('input');
			form.submit();
			form.get().find('.fmdbext-phone .fmdb-validation-error').should('be.visible');
		});
	});

	it('stays the plain phone field when intl-tel-input lists none of the allowed countries', () => {
		cy.login();
		createPublishedLiveFormPage(
			'phone-unlisted-form',
			'Phone Unlisted Form',
			// Antarctica has no dial code, so intl-tel-input does not list it.
			[getPhoneNode({name: 'phone', title: 'Antarctic phone', countrySelector: true, allowedCountries: ['AQ']})],
			'phone-unlisted-form-page',
			'Phone unlisted form page',
			{actions: [SAVE_TO_JCR_ACTION]}
		).then(result => {
			cy.logout();
			cy.on('window:before:load', win => {
				cy.stub(win.console, 'warn').as('warn');
			});
			const form = visitLiveForm(result.livePath);
			form.waitUntilHydrated();
			cy.get('@warn', {timeout: ITI_TIMEOUT}).should('have.been.calledWithMatch', 'country selector of the phone field did not start');

			form.get().find('.fmdbext-phone .iti').should('not.exist');
			form.get().find('.fmdbext-phone-input').should('have.attr', 'name', 'phone')
				.and('have.attr', 'pattern');
			form.get().find('.fmdbext-phone-input').type('+33 6 12 34 56 78');
			form.submit();
			form.waitForSubmit();

			cy.login();
			storedValue('phone-unlisted-form').should('eq', '+33 6 12 34 56 78');
		});
	});

	it('asks for a country when none is selected', () => {
		browserLanguages(['en']);
		const form = openForm(resetLivePath);

		wrapperOf('other').find('.iti__selected-dial-code').should('have.text', '');
		field('other').type('612345678');
		form.submit();
		wrapperOf('other').find('.fmdb-validation-error').should('be.visible')
			.and('have.text', 'Choose the country of the number.');
	});

	it('takes a prefilled number, locks or hides it as the prefill asks, and hides no number it refuses', () => {
		browserLanguages(['en']);
		openForm(resetLivePath);

		prefill('phone', '+33612345678', 'readOnly');
		field('phone').should('have.value', '6 12 34 56 78').and('have.attr', 'readonly');
		wrapperOf('phone').should('have.attr', 'data-fmdb-prefilled', 'readonly')
			.find('.iti__selected-country').should('have.attr', 'disabled');
		cy.get('input[type="hidden"][name="phone"]').should('have.value', '+33612345678');

		prefill('other', '+33612', 'hidden');
		wrapperOf('other').should('be.visible').and('not.have.attr', 'data-fmdb-prefilled');
		prefill('other', '+41791234567', 'hidden');
		wrapperOf('other').should('not.be.visible').and('have.attr', 'data-fmdb-prefilled', 'hidden');
	});

	it('applies a prefill that came before the selector started, and shows a hidden number the selector refuses', () => {
		browserLanguages(['en']);
		refetchAssets();
		cy.intercept('GET', CHUNK('intlTelInput'), req => {
			req.on('response', res => {
				res.setDelay(4000);
			});
		}).as('core');
		const form = visitLiveForm(resetLivePath);
		form.waitUntilHydrated();

		// What the prefill script does to a field whose named control is the plain input.
		field('phone').should('have.attr', 'name', 'phone').then($input => {
			$input.val('+41 79 765 43 21');
			$input.prop('readOnly', true);
			($input[0].closest('[data-fmdb-node-name]') as HTMLElement).dataset.fmdbPrefilled = 'readonly';
		});
		field('other').should('have.attr', 'name', 'other').then($input => {
			$input.val('+33 612345');
			const wrapper = $input[0].closest('[data-fmdb-node-name]') as HTMLElement;
			wrapper.dataset.fmdbPrefilled = 'hidden';
			wrapper.style.display = 'none';
			wrapper.setAttribute('aria-hidden', 'true');
		});
		cy.wait('@core');

		wrapperOf('phone').find('.iti__selected-country', {timeout: ITI_TIMEOUT}).should('have.attr', 'disabled');
		cy.get('input[type="hidden"][name="phone"]').should('have.value', '+41797654321');
		wrapperOf('other').should('be.visible').and('not.have.attr', 'data-fmdb-prefilled');
	});

	it('keeps a number typed before the selector started, and judges a hidden prefill of that time by the selector rules', () => {
		browserLanguages(['en']);
		refetchAssets();
		cy.intercept('GET', CHUNK('intlTelInput'), req => {
			req.on('response', res => {
				res.setDelay(4000);
			});
		}).as('core');
		const form = visitLiveForm(resetLivePath);
		form.waitUntilHydrated();

		// Cypress types untrusted events, and the island counts only the visitor's own.
		field('other').should('have.attr', 'name', 'other').focus();
		field('other').then(() => Cypress.automation('remote:debugger:protocol', {command: 'Input.insertText', params: {text: '+41 79 765 43 21'}}));
		// The spaced number fails the pattern and the maxlength of the plain input, and its E.164 form holds both.
		field('strict').should('have.attr', 'name', 'strict').then($input => {
			$input.val('+33 6 12 34 56 78');
			const wrapper = $input[0].closest('[data-fmdb-node-name]') as HTMLElement;
			wrapper.dataset.fmdbPrefilled = 'hidden';
			wrapper.style.display = 'none';
			wrapper.setAttribute('aria-hidden', 'true');
		});
		// A prefill writes the value property, and the value attribute keeps the author's default.
		field('plus').should('have.attr', 'name', 'plus').then($input => {
			$input.val('079 765 43 21');
		});
		cy.wait('@core');

		wrapperOf('strict').find('.iti', {timeout: ITI_TIMEOUT}).should('exist');
		cy.get('input[type="hidden"][name="plus"]').should('have.value', '+41797654321');
		cy.get('input[type="hidden"][name="strict"]').should('have.value', '+33612345678');
		wrapperOf('strict').should('have.attr', 'data-fmdb-prefilled', 'hidden');
		field('strict').should('have.value', '6 12 34 56 78');
		field('strict').should('not.have.attr', 'pattern');
		field('strict').should('not.have.attr', 'minlength');
		field('strict').should('not.have.attr', 'maxlength');
		cy.get('input[type="hidden"][name="other"]').should('have.value', '+41797654321');
		prefill('other', '+33 6 12 34 56 78');
		cy.get('input[type="hidden"][name="other"]').should('have.value', '+41797654321');
	});

	it('starts the selector before the page has finished loading', () => {
		type Timed = Window & {fmdbStartedAt?: number; fmdbLoadedAt?: number};
		browserLanguages(['fr-FR']);
		// The load event comes after the longest start that the other tests allow.
		cy.intercept('GET', '**/fmdb-slow-load-probe.png', {statusCode: 204, delay: ITI_TIMEOUT});
		cy.on('window:before:load', (win: Timed) => {
			win.addEventListener('DOMContentLoaded', () => {
				const probe = win.document.createElement('img');
				probe.src = '/fmdb-slow-load-probe.png';
				win.document.body.append(probe);
			});
			win.addEventListener('load', () => {
				win.fmdbLoadedAt = win.performance.now();
			});
			const watch = win.setInterval(() => {
				if (win.document.querySelector('input[type="hidden"][name="phone"]')) {
					win.fmdbStartedAt = win.performance.now();
					win.clearInterval(watch);
				}
			}, 50);
		});
		visitLiveForm(livePath);

		cy.window().its('fmdbLoadedAt').should('be.a', 'number');
		cy.window().then((win: Timed) => {
			expect(win.fmdbStartedAt, 'the start of the selector').to.be.lessThan(win.fmdbLoadedAt ?? 0);
		});
	});

	it('goes back to the suggested country and the default value on a reset, then keeps what a prefill script writes again', () => {
		browserLanguages(['en']);
		const form = openForm(resetLivePath);

		cy.get('input[type="hidden"][name="phone"]').should('have.value', '+41791234567');
		wrapperOf('phone').find('.iti__selected-country').click();
		wrapperOf('phone').find('li.iti__country[data-iso2="de"]').click();
		prefill('phone', '+33612345678', 'readOnly');
		form.reset();

		wrapperOf('phone').find('.iti__selected-country .iti__flag').should('have.class', 'iti__ch');
		field('phone').should('not.have.attr', 'readonly');
		wrapperOf('phone').should('not.have.attr', 'data-fmdb-prefilled');
		cy.get('input[type="hidden"][name="phone"]').should('have.value', '+41791234567');

		// A prefill script fills the form again once the form announces its reset.
		cy.document().then(doc => doc.addEventListener('formidable:reset', () => {
			doc.querySelector('input[type="hidden"][name="phone"]')?.dispatchEvent(
				new CustomEvent('formidable:prefill', {bubbles: true, detail: {value: '+33612345678', then: 'readOnly'}}));
		}));
		form.reset();
		field('phone').should('have.value', '6 12 34 56 78').and('have.attr', 'readonly');
		cy.get('input[type="hidden"][name="phone"]').should('have.value', '+33612345678');
	});

	it('speaks the language of the page', () => {
		browserLanguages(['fr-FR']);
		const form = openForm(resetLivePath, 'fr');

		wrapperOf('other').find('.iti__selected-country').click();
		wrapperOf('other').find('li.iti__country[data-iso2="de"] .iti__country-name').should('contain.text', 'Allemagne');
		wrapperOf('other').find('li.iti__country[data-iso2="de"]').click();
		field('other').type('89');
		form.submit();
		wrapperOf('other').find('.fmdb-validation-error').should('be.visible')
			.and('have.text', 'Saisissez un numéro de téléphone valide pour le pays sélectionné.');
	});
});
