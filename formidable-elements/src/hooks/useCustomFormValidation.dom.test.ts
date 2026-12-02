// @vitest-environment jsdom
import {beforeEach, describe, expect, it, vi} from 'vitest';
import '~/utils/testSupport/cssEscape';
import {showFieldError} from '~/utils/validationUtils';
import {validateInputs} from './useCustomFormValidation';

// The hook's effect is not exercised here; React is mocked so the module loads without react-dom.
vi.mock('react', () => ({useEffect: () => undefined}));

const formOf = (html: string): HTMLFormElement => {
	document.body.innerHTML = `<form>${html}</form>`;
	return document.querySelector('form')!;
};

describe('validateInputs and an error another client drew', () => {
	beforeEach(() => {
		document.body.innerHTML = '';
	});

	it('keeps the HTML error of a control held invalid by a custom validity alone', () => {
		// A field action's refusal: the contributor's HTML under the field, the plain text in customValidity.
		const form = formOf('<div class="fmdb-form-group"><input name="email" value="ada@nowhere.test"/></div>');
		const input = form.querySelector('input')!;
		input.setCustomValidity('See the policy');
		showFieldError(input, 'See <a href="/policy">the policy</a>', {html: true});

		expect(validateInputs(form)).toBe(false);

		expect(form.querySelector('.fmdb-validation-error')!.innerHTML).toBe('See <a href="/policy">the policy</a>');
		expect(document.activeElement).toBe(input);
	});

	it('draws its own text when a constraint of the control fails, whatever was under it', () => {
		const form = formOf('<div class="fmdb-form-group"><input name="email" required data-fmdb-msg-value-missing="Please fill in your email"/></div>');
		const input = form.querySelector('input')!;
		input.setCustomValidity('See the policy');
		showFieldError(input, 'See <a href="/policy">the policy</a>', {html: true});

		expect(validateInputs(form)).toBe(false);

		expect(form.querySelector('.fmdb-validation-error')!.innerHTML).toBe('Please fill in your email');
	});

	it('draws the custom validity text when nothing was drawn yet', () => {
		const form = formOf('<div class="fmdb-form-group"><input name="email" value="x"/></div>');
		form.querySelector('input')!.setCustomValidity('Not this one');

		expect(validateInputs(form)).toBe(false);

		expect(form.querySelector('.fmdb-validation-error')!.textContent).toBe('Not this one');
	});
});

describe('validateInputs and a file field that kept no file', () => {
	it('blocks the submission, keeps the field\'s own message and focuses the field', () => {
		const form = formOf('<div class="fmdb-form-group"><input type="file" name="document"/></div><input name="other" value="x"/>');
		const input = form.querySelector<HTMLInputElement>('input[type="file"]')!;
		const message = 'The file "<b>big</b>.pdf" is too large. The maximum size is 2 MB.';
		input.setCustomValidity(message);
		showFieldError(input, message, {live: false});

		expect(validateInputs(form)).toBe(false);

		const error = form.querySelector('.fmdb-validation-error')!;
		expect(error.textContent).toBe(message);
		expect(error.querySelector('b')).toBeNull();
		expect(error.getAttribute('role')).toBeNull();
		expect(input.getAttribute('aria-invalid')).toBe('true');
		expect(document.activeElement).toBe(input);
	});

	it('keeps the field\'s own message on a required field, which is empty too', () => {
		const form = formOf('<div class="fmdb-form-group"><input type="file" name="document" required data-fmdb-msg-value-missing="Please select a file"/></div>');
		const input = form.querySelector<HTMLInputElement>('input[type="file"]')!;
		const message = 'The file "big.pdf" is too large. The maximum size is 2 MB.';
		input.setCustomValidity(message);
		showFieldError(input, message, {live: false});

		expect(validateInputs(form)).toBe(false);

		expect(input.validity.valueMissing).toBe(true);
		expect(form.querySelector('.fmdb-validation-error')!.textContent).toBe(message);
	});

	it('says the field is required once its own message is lifted', () => {
		const form = formOf('<div class="fmdb-form-group"><input type="file" name="document" required data-fmdb-msg-value-missing="Please select a file"/></div>');

		expect(validateInputs(form)).toBe(false);

		expect(form.querySelector('.fmdb-validation-error')!.textContent).toBe('Please select a file');
	});

	it('lets the submission through once the field lifted its validity', () => {
		const form = formOf('<div class="fmdb-form-group"><input type="file" name="document"/></div>');
		const input = form.querySelector<HTMLInputElement>('input[type="file"]')!;
		input.setCustomValidity('too large');
		showFieldError(input, 'too large', {live: false});
		input.setCustomValidity('');

		expect(validateInputs(form)).toBe(true);
		expect(form.querySelector('.fmdb-validation-error')).toBeNull();
	});
});
