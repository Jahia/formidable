// @vitest-environment jsdom
import {type FormEvent} from 'react';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import '~/utils/testSupport/cssEscape';
import {fileKey} from '~/utils/fileUtils';
import {refusedFileKeys} from '~/utils/uploadRefusals';
import {SUBMITTED_EVENT, useFormSubmission} from './useFormSubmission';

/**
 * The submission hook driven end to end against a fake `XMLHttpRequest`: the minimum feedback
 * pause (#327) under fake timers, and what a rejection naming fields does (a field action's
 * refusal, FMDB-015, and its cap, FMDB-017) with the asynchronous pre-validation the field actions
 * settle in, under real timers.
 *
 * React's state is the one seam mocked: `useState` and `useRef` become plain holders, so the hook runs
 * as a function and `handleSubmit` is driven directly. Rendering it would need react-dom, which this
 * module does not depend on. `vi.mock` is hoisted above the imports, so the static import of the hook
 * already sees the mocked React.
 */
const react = vi.hoisted(() => ({setters: [] as Array<ReturnType<typeof vi.fn>>}));
vi.mock('react', () => ({
	useState: <T,>(initial: T) => {
		const set = vi.fn();
		react.setters.push(set);
		return [initial, set];
	},
	useRef: <T,>(initial: T) => ({current: initial}),
}));

/** The request the hook sends, answered by the test when it decides the server has taken long enough. */
class FakeXhr {
	status = 0;
	responseText = '';
	withCredentials = false;
	onload: (() => void) | null = null;
	onerror: (() => void) | null = null;
	opened: {method: string; url: string} | undefined;
	readonly headers: Record<string, string> = {};

	open(method: string, url: string) {
		this.opened = {method, url};
	}

	setRequestHeader(name: string, value: string) {
		this.headers[name] = value;
	}

	send() {
		requests.push(this);
	}

	answer(status: number, body: string) {
		this.status = status;
		this.responseText = body;
		this.onload?.();
	}
}

/** The requests sent, in order; the test answers the last one. Cleared before each test. */
const requests: FakeXhr[] = [];

const TOO_MUCH_DATA = 'The form sent too much data.';

const labels = {
	captchaRequired: 'captcha',
	errorCode: (code: string) => `Code : ${code}`,
	actionsProgress: (completed: number, total: number) => `${completed}/${total}`,
	maintenanceUnavailable: 'maintenance',
	upload: {
		fileTooLarge: (name: string, limit: string) => `The file "${name}" is too large. The maximum size is ${limit}.`,
		tooManyFiles: (max: number) => `Too many files. You can send ${max} files at most.`,
		fileType: (name: string, allowedTypes: string | undefined) => {
			const refused = `The type of the file "${name}" is not allowed.`;
			return allowedTypes === undefined ? refused : `${refused} Allowed formats: ${allowedTypes}.`;
		},
		requestTooLarge: 'The files are too large together. Send smaller or fewer files.',
		tooMuchData: TOO_MUCH_DATA,
	},
};

/**
 * The component the hook runs in, as it runs in Form.client.tsx — a function component in shape,
 * called directly since React is the mock above (what a hook-rendering test utility does under the hood).
 */
function SubmittingForm(options: Parameters<typeof useFormSubmission>[0]) {
	return useFormSubmission(options);
}

/** The hook mounted on a fresh form with the given fields, its setters by rank, for a test that submits more than once. */
function hookOn(html: string) {
	react.setters.length = 0;
	const hook = SubmittingForm({formId: 'form-under-test', locale: 'en', isMultiStep: false, isLastStep: true, setCurrentStep: () => undefined, labels});
	document.body.innerHTML = `<form>${html}</form>`;
	return {handleSubmit: hook.handleSubmit, setters: react.setters.slice()};
}

const eventOn = (form: HTMLFormElement) => ({preventDefault: () => undefined, currentTarget: form} as unknown as FormEvent<HTMLFormElement>);

/**
 * Submits a form and hands back the hook's state setters. The hook's `useState` calls come in a fixed
 * order — message, message type, loading, captcha — so the setters are read by rank; `onRefused` is the
 * island's callback, mocked.
 */
function submitForm(html: string, preValidate?: () => boolean | Promise<boolean>) {
	react.setters.length = 0;
	const onRefused = vi.fn();
	const {handleSubmit} = SubmittingForm({
		formId: 'form-under-test',
		locale: 'en',
		isMultiStep: false,
		isLastStep: true,
		setCurrentStep: () => undefined,
		labels,
		onRefused,
	});
	document.body.innerHTML = `<form>${html}</form>`;
	const form = document.querySelector('form')!;
	const done = handleSubmit({preventDefault: () => undefined, currentTarget: form} as unknown as FormEvent<HTMLFormElement>, preValidate);
	const [setMessage, setMessageType, setIsLoading] = react.setters;
	return {
		form,
		done,
		setMessage,
		setMessageType,
		setIsLoading,
		onRefused,
		successShown: () => setMessageType.mock.calls.some(([type]) => type === 'success'),
	};
}

describe('useFormSubmission: the minimum feedback pause is a floor', () => {
	/** Hears the accepted submission bubble up from the form; the body keeps its listeners across replaceChildren. */
	const submitted = vi.fn();

	beforeEach(() => {
		vi.useFakeTimers();
		vi.stubGlobal('XMLHttpRequest', FakeXhr);
		requests.length = 0;
		submitted.mockClear();
		document.body.addEventListener(SUBMITTED_EVENT, submitted);
	});

	afterEach(() => {
		document.body.removeEventListener(SUBMITTED_EVENT, submitted);
		vi.useRealTimers();
		vi.unstubAllGlobals();
		document.body.replaceChildren();
	});

	it('waits nothing more after an answer slower than the floor', async () => {
		const {successShown} = submitForm('');
		await vi.advanceTimersByTimeAsync(1200);
		requests.at(-1)?.answer(200, '{"success":true}');

		await vi.advanceTimersByTimeAsync(0);

		expect(successShown()).toBe(true);
		expect(vi.getTimerCount()).toBe(0);
	});

	it('completes the floor after a fast answer, counted from the spinner, not from the answer', async () => {
		const {successShown} = submitForm('');
		await vi.advanceTimersByTimeAsync(40);
		requests.at(-1)?.answer(200, '{"success":true}');

		await vi.advanceTimersByTimeAsync(459);
		expect(successShown()).toBe(false);

		await vi.advanceTimersByTimeAsync(1);
		expect(successShown()).toBe(true);
	});

	it('announces the accepted submission before the pause, not after it', async () => {
		const {successShown} = submitForm('');
		await vi.advanceTimersByTimeAsync(40);
		requests.at(-1)?.answer(200, '{"success":true}');
		await vi.advanceTimersByTimeAsync(0);

		// the page hears of the acceptance at once: a listener (a third-party script) never pays the floor
		expect(submitted).toHaveBeenCalledOnce();
		expect(successShown()).toBe(false);

		await vi.advanceTimersByTimeAsync(460);
		expect(successShown()).toBe(true);
	});
});

describe('useFormSubmission: a rejection that names a field', () => {
	const EMAIL_FIELD = '<div class="fmdb-form-group"><input name="email" value="ada@nowhere.test"/></div>';
	/** The request leaves a few microtasks after the call: one macrotask lets them run. */
	const settled = () => new Promise(resolve => setTimeout(resolve, 0));
	const refusal = (errorCode: string, field: string, html: string) =>
		JSON.stringify({success: false, errorCode, messages: [{level: 'error', html, field}]});

	beforeEach(() => {
		vi.useRealTimers();
		vi.stubGlobal('XMLHttpRequest', FakeXhr);
		vi.spyOn(console, 'error').mockImplementation(() => undefined);
		requests.length = 0;
	});

	afterEach(() => {
		vi.unstubAllGlobals();
		vi.restoreAllMocks();
		document.body.replaceChildren();
	});

	it('anchors a field action refusal under its field, hands the control over to the island, shows no global message', async () => {
		const {form, done, setMessage, setMessageType, setIsLoading, onRefused} = submitForm(EMAIL_FIELD);
		await settled();
		requests[0].answer(422, refusal('FMDB-015', 'email', 'We do <b>not</b> know this domain'));
		await done;

		const input = form.querySelector('input')!;
		expect(form.querySelector('.fmdb-form-group > .fmdb-validation-error')!.innerHTML).toBe('We do <b>not</b> know this domain');
		expect(input.validity.customError).toBe(true);
		// the island brings it on screen and focuses it once the form shows again (the spinner hides it)
		expect(onRefused).toHaveBeenCalledExactlyOnceWith(input);
		// the message of an earlier attempt is cleared as the request leaves; nothing is written after the refusal
		expect(setMessageType.mock.calls).toEqual([[null]]);
		expect(setMessage.mock.calls).toEqual([[null]]);
		expect(setIsLoading).toHaveBeenLastCalledWith(false);
	});

	it('anchors the message of the other field-naming rejection and keeps the global message with its code', async () => {
		const {form, done, setMessage, setMessageType} = submitForm(EMAIL_FIELD);
		await settled();
		requests[0].answer(422, refusal('FMDB-017', 'email', 'Too many answers'));
		await done;

		expect(form.querySelector('.fmdb-validation-error')!.textContent).toBe('Too many answers');
		expect(setMessageType).toHaveBeenCalledWith('error');
		// the code line is the label's own, separator included: French puts a space before the colon
		expect(setMessage.mock.calls.at(-1)?.[0]).toContain('Code : FMDB-017');
	});

	it('falls back on the global message when the refused field is not in the form', async () => {
		const {form, done, setMessageType} = submitForm(EMAIL_FIELD);
		await settled();
		requests[0].answer(422, refusal('FMDB-015', 'phone', 'no'));
		await done;

		expect(form.querySelector('.fmdb-validation-error')).toBeNull();
		expect(setMessageType).toHaveBeenCalledWith('error');
	});

	it('waits for an asynchronous pre-validation and sends nothing when it refuses', async () => {
		let release: (value: boolean) => void = () => undefined;
		const {done, setIsLoading} = submitForm(EMAIL_FIELD, () => new Promise<boolean>(resolve => {
			release = resolve;
		}));
		await settled();
		expect(requests).toHaveLength(0);
		expect(setIsLoading).not.toHaveBeenCalled();

		release(false);
		await done;

		expect(requests).toHaveLength(0);
		expect(setIsLoading).not.toHaveBeenCalled();
	});

	it('forgets the message of a failed attempt when the next one leaves: a refusal reads alone', async () => {
		const {handleSubmit, setters} = hookOn(EMAIL_FIELD);
		const [setMessage, setMessageType] = setters;
		const form = document.querySelector('form')!;
		const first = handleSubmit(eventOn(form));
		await settled();
		requests[0].answer(503, '{}');
		await first;
		expect(setMessageType).toHaveBeenLastCalledWith('error');

		const second = handleSubmit(eventOn(form));
		await settled();
		expect(requests).toHaveLength(2);
		requests[1].answer(422, refusal('FMDB-015', 'email', 'no'));
		await second;

		expect(setMessage).toHaveBeenLastCalledWith(null);
		expect(setMessageType).toHaveBeenLastCalledWith(null);
		expect(form.querySelector('.fmdb-validation-error')!.textContent).toBe('no');
	});

	it('ignores a second click while a submission is in progress, and takes the next one once it is over', async () => {
		const {handleSubmit} = hookOn(EMAIL_FIELD);
		const form = document.querySelector('form')!;
		const first = handleSubmit(eventOn(form));
		const twin = handleSubmit(eventOn(form));
		await settled();
		expect(requests).toHaveLength(1);
		requests[0].answer(503, '{}');
		await Promise.all([first, twin]);

		const next = handleSubmit(eventOn(form));
		await settled();
		expect(requests).toHaveLength(2);
		requests[1].answer(503, '{}');
		await next;
	});

	it('empties the password controls after a refusal, and only them', async () => {
		const {form, done} = submitForm(`${EMAIL_FIELD}<div class="fmdb-form-group"><input type="password" name="password" value="Sup3r-Secret!"/></div>`);
		await settled();
		requests[0].answer(422, refusal('FMDB-015', 'email', 'We do not know this domain'));
		await done;

		expect(form.querySelector<HTMLInputElement>('input[type="password"]')!.value).toBe('');
		// the visitor retypes the password, not the whole form
		expect(form.querySelector<HTMLInputElement>('input[name="email"]')!.value).toBe('ada@nowhere.test');
	});

	it('empties every text control of a sensitive field after a refusal, whatever its type, and leaves its toggle alone', async () => {
		// a third-party sensitive type: a PIN in a tel input, a textarea, a show/hide checkbox
		const {form, done} = submitForm(`${EMAIL_FIELD}
			<div data-fmdb-node-name="pin" data-fmdb-sensitive="true">
				<input type="tel" name="pin" value="4821"/>
				<textarea name="pinNote">kept secret</textarea>
				<input type="checkbox" name="pinShown" value="on" checked/>
			</div>`);
		const inputs: string[] = [];
		form.addEventListener('input', event => inputs.push((event.target as HTMLInputElement).name));
		await settled();
		requests[0].answer(422, refusal('FMDB-015', 'email', 'We do not know this domain'));
		await done;

		expect(form.querySelector<HTMLInputElement>('input[name="pin"]')!.value).toBe('');
		expect(form.querySelector<HTMLTextAreaElement>('textarea')!.value).toBe('');
		expect(form.querySelector<HTMLInputElement>('input[name="pinShown"]')!.value).toBe('on');
		expect(form.querySelector<HTMLInputElement>('input[name="email"]')!.value).toBe('ada@nowhere.test');
		// each emptied control tells its listeners, as the visitor's own typing would: none other
		expect(inputs).toEqual(['pin', 'pinNote']);
	});

	it('empties a control React drives through the native setter, so its onChange sees the empty value', async () => {
		const {form, done} = submitForm(`${EMAIL_FIELD}<div data-fmdb-sensitive="true"><input type="text" name="pin" value="4821"/></div>`);
		const pin = form.querySelector<HTMLInputElement>('input[name="pin"]')!;
		// React's value tracker: its own setter on the element records the value, and an input event whose
		// value equals the recorded one is no change, so onChange never fires and the next render writes it back
		const native = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!;
		let tracked = pin.value;
		Object.defineProperty(pin, 'value', {
			get: () => native.get!.call(pin),
			set: (value: string) => {
				tracked = value;
				native.set!.call(pin, value);
			},
		});
		const changes: string[] = [];
		form.addEventListener('input', event => {
			const value = (event.target as HTMLInputElement).value;
			if (value !== tracked) changes.push(value);
		});
		await settled();
		requests[0].answer(422, refusal('FMDB-015', 'email', 'We do not know this domain'));
		await done;

		expect(pin.value).toBe('');
		expect(changes).toEqual(['']);
	});

	it('empties the sensitive field only, when a plain field shares its name', async () => {
		const {form, done} = submitForm(`
			<div data-fmdb-node-name="code"><input type="text" name="code" value="ABC"/></div>
			<div data-fmdb-node-name="code" data-fmdb-sensitive="true"><input type="text" name="code" value="4821"/></div>`);
		await settled();
		requests[0].answer(503, '{}');
		await done;

		const [plain, secret] = Array.from(form.querySelectorAll<HTMLInputElement>('input[name="code"]'));
		expect(secret.value).toBe('');
		expect(plain.value).toBe('ABC');
	});

	it('empties the password controls when the request never gets an answer', async () => {
		const {form, done} = submitForm('<input type="password" name="password" value="Sup3r-Secret!"/>');
		await settled();
		requests[0].onerror?.();
		await done;

		expect(form.querySelector<HTMLInputElement>('input[type="password"]')!.value).toBe('');
	});

	it('sends once the asynchronous pre-validation accepts, the spinner shown from then', async () => {
		const {done, setIsLoading} = submitForm(EMAIL_FIELD, () => Promise.resolve(true));
		await settled();

		expect(requests).toHaveLength(1);
		expect(setIsLoading).toHaveBeenCalledWith(true);
		requests[0].answer(200, '{"success":true}');
		await done;
	});
});

describe('useFormSubmission: what an action answers', () => {
	const assign = vi.fn();
	/** The listener of the submitted event a test installs, removed after it. */
	let listener: ((event: Event) => void) | undefined;
	/** Installs a listener that hands the event's `waitUntil` the promise `promise()` gives. */
	const listenWith = (promise: () => Promise<unknown>) => {
		listener = event => (event as CustomEvent<{waitUntil: (p: Promise<unknown>) => void}>).detail.waitUntil(promise());
		document.body.addEventListener(SUBMITTED_EVENT, listener);
	};
	/** The success message is held back by the feedback floor, and a redirect leaves in a task of its own: fake timers move both. */
	beforeEach(() => {
		vi.useFakeTimers();
		vi.stubGlobal('XMLHttpRequest', FakeXhr);
		vi.stubGlobal('location', {assign, href: 'https://www.example.com/fr/connexion'});
		vi.spyOn(console, 'error').mockImplementation(() => undefined);
		requests.length = 0;
		assign.mockClear();
	});

	afterEach(() => {
		if (listener) document.body.removeEventListener(SUBMITTED_EVENT, listener);
		listener = undefined;
		vi.useRealTimers();
		vi.unstubAllGlobals();
		vi.restoreAllMocks();
		document.body.replaceChildren();
	});

	const accepted = async (body: string) => {
		const result = submitForm('');
		await vi.advanceTimersByTimeAsync(0);
		requests.at(-1)?.answer(200, body);
		await vi.advanceTimersByTimeAsync(600);
		return result;
	};

	it('navigates to the redirect instead of showing the success message, the spinner left on', async () => {
		const {successShown, setMessage, setIsLoading} = await accepted('{"success":true,"redirect":"/sites/mysite/account.html","userMessage":"Welcome."}');

		expect(assign).toHaveBeenCalledExactlyOnceWith('/sites/mysite/account.html');
		expect(successShown()).toBe(false);
		// the action's own sentence beside a redirect is not shown either
		expect(setMessage).not.toHaveBeenCalledWith('Welcome.');
		expect(setIsLoading).toHaveBeenLastCalledWith(true);
	});

	it('navigates in a task of its own, without waiting for the feedback pause, when no listener asked to wait', async () => {
		const result = submitForm('');
		await vi.advanceTimersByTimeAsync(0);
		requests.at(-1)?.answer(200, '{"success":true,"redirect":"/home.html"}');
		await vi.advanceTimersByTimeAsync(1);

		expect(assign).toHaveBeenCalledExactlyOnceWith('/home.html');
		expect(result.successShown()).toBe(false);
	});

	it('holds the redirect until the promise a listener handed to waitUntil settles, the spinner left on', async () => {
		let release: () => void = () => undefined;
		listenWith(() => new Promise<void>(resolve => {
			release = resolve;
		}));
		const {setIsLoading} = submitForm('');
		await vi.advanceTimersByTimeAsync(0);
		requests.at(-1)?.answer(200, '{"success":true,"redirect":"/home.html"}');
		await vi.advanceTimersByTimeAsync(500);
		expect(assign).not.toHaveBeenCalled();
		expect(setIsLoading).toHaveBeenLastCalledWith(true);

		release();
		await vi.advanceTimersByTimeAsync(1);

		expect(assign).toHaveBeenCalledExactlyOnceWith('/home.html');
	});

	it('navigates after one second when the promise of a listener never settles', async () => {
		listenWith(() => new Promise(() => undefined));
		submitForm('');
		await vi.advanceTimersByTimeAsync(0);
		requests.at(-1)?.answer(200, '{"success":true,"redirect":"/home.html"}');
		await vi.advanceTimersByTimeAsync(999);
		expect(assign).not.toHaveBeenCalled();

		await vi.advanceTimersByTimeAsync(2);

		expect(assign).toHaveBeenCalledExactlyOnceWith('/home.html');
	});

	it('navigates when the promise of a listener rejects', async () => {
		listenWith(() => Promise.reject(new Error('jCustomer is down')));
		submitForm('');
		await vi.advanceTimersByTimeAsync(0);
		requests.at(-1)?.answer(200, '{"success":true,"redirect":"/home.html"}');
		await vi.advanceTimersByTimeAsync(1);

		expect(assign).toHaveBeenCalledExactlyOnceWith('/home.html');
	});

	it('waits for nothing without a redirect, whatever a listener handed to waitUntil', async () => {
		listenWith(() => new Promise(() => undefined));
		const {successShown} = await accepted('{"success":true}');

		expect(successShown()).toBe(true);
	});

	it('ends at once as a submission without redirect when the target only changes the fragment', async () => {
		const {form, successShown, setIsLoading} = submitForm('<input name="city" value="Paris"/>');
		const reset = vi.fn();
		form.addEventListener('reset', reset);
		await vi.advanceTimersByTimeAsync(0);
		requests.at(-1)?.answer(200, '{"success":true,"redirect":"/fr/connexion#merci"}');
		await vi.advanceTimersByTimeAsync(1);

		expect(assign).toHaveBeenCalledExactlyOnceWith('/fr/connexion#merci');
		expect(successShown()).toBe(true);
		expect(setIsLoading).toHaveBeenLastCalledWith(false);
		expect(reset).toHaveBeenCalledOnce();
		// no fallback timer left to run
		expect(vi.getTimerCount()).toBe(0);
	});

	it('stops the spinner and shows the success message when the redirect leaves the page in place, the form kept as it is', async () => {
		const {form, successShown, setIsLoading} = submitForm('<input name="city" value="Paris"/>');
		const reset = vi.fn();
		form.addEventListener('reset', reset);
		form.querySelector('input')!.value = 'Lyon';
		await vi.advanceTimersByTimeAsync(0);
		requests.at(-1)?.answer(200, '{"success":true,"redirect":"/files/brochure.zip"}');
		await vi.advanceTimersByTimeAsync(600);
		expect(assign).toHaveBeenCalledExactlyOnceWith('/files/brochure.zip');
		expect(successShown()).toBe(false);

		await vi.advanceTimersByTimeAsync(3000);

		expect(successShown()).toBe(true);
		expect(setIsLoading).toHaveBeenLastCalledWith(false);
		// a next page slow to answer may still replace this one: nothing it would show is undone
		expect(reset).not.toHaveBeenCalled();
		expect(form.querySelector('input')!.value).toBe('Lyon');
	});

	it('empties the secrets, and only them, when the redirect leaves the page in place', async () => {
		const {form} = submitForm(`<input name="city" value="Paris"/><input type="password" name="password" value="Sup3r-Secret!"/>
			<div data-fmdb-node-name="pin" data-fmdb-sensitive="true"><input type="text" name="pin" value="4821"/></div>`);
		await vi.advanceTimersByTimeAsync(0);
		requests.at(-1)?.answer(200, '{"success":true,"redirect":"/files/brochure.zip"}');
		await vi.advanceTimersByTimeAsync(600);
		// the next page may still come: until the fallback, nothing is touched
		expect(form.querySelector<HTMLInputElement>('input[name="password"]')!.value).toBe('Sup3r-Secret!');

		await vi.advanceTimersByTimeAsync(3000);

		expect(form.querySelector<HTMLInputElement>('input[name="password"]')!.value).toBe('');
		expect(form.querySelector<HTMLInputElement>('input[name="pin"]')!.value).toBe('');
		expect(form.querySelector<HTMLInputElement>('input[name="city"]')!.value).toBe('Paris');
	});

	it('shows the success outcome when the browser brings the page back from its back-forward cache', async () => {
		const {successShown, setIsLoading} = await accepted('{"success":true,"redirect":"/home.html"}');
		const restored = new Event('pageshow');
		Object.defineProperty(restored, 'persisted', {value: true});

		globalThis.dispatchEvent(restored);

		expect(successShown()).toBe(true);
		expect(setIsLoading).toHaveBeenLastCalledWith(false);
	});

	it('navigates to an absolute https URL, the second kind of redirect', async () => {
		await accepted('{"success":true,"redirect":"https://www.example.com/merci"}');

		expect(assign).toHaveBeenCalledExactlyOnceWith('https://www.example.com/merci');
	});

	it('refuses a redirect that is neither a path of this server nor an absolute http(s) URL, whatever the body says', async () => {
		for (const hostile of ['//evil.example', String.raw`/\\evil.example`, 'javascript:alert(1)', 'https://user@evil.example/', 'home.html', '/a b', '/a\uFEFFb', '']) {
			await accepted(JSON.stringify({success: true, redirect: hostile}));
		}
		await accepted('{"success":true,"redirect":42}');

		expect(assign).not.toHaveBeenCalled();
	});

	it('shows the action\'s own sentence instead of the form\'s submission message', async () => {
		const {setMessage} = await accepted('{"success":true,"userMessage":"Check your mailbox to activate your account."}');

		expect(setMessage).toHaveBeenLastCalledWith('Check your mailbox to activate your account.');
	});

	it('keeps the form\'s message when the action said nothing', async () => {
		const {setMessage} = await accepted('{"success":true}');

		expect(setMessage).toHaveBeenLastCalledWith('Form submitted successfully!');
		expect(assign).not.toHaveBeenCalled();
	});
});

describe('useFormSubmission: an upload refusal', () => {
	const FILE_FIELD = '<div class="fmdb-form-group" data-fmdb-node-name="document">'
		+ '<input type="file" name="document" data-fmdb-allowed-formats="&quot;.pdf&quot;"/></div>'
		+ '<div class="fmdb-form-group"><input name="email" value="ada@nowhere.test"/></div>';
	const settled = () => new Promise(resolve => setTimeout(resolve, 0));
	const REPORT = 'report.pdf';
	const FILE_INPUT = 'input[type="file"]';
	const refusal = (errorCode: string, upload?: Record<string, unknown>) => JSON.stringify({success: false, errorCode, upload});
	/** What the box above the form reads: it renders HTML. */
	const textOf = (html: string | null): string => {
		const box = document.createElement('div');
		box.innerHTML = html ?? '';
		return box.textContent ?? '';
	};

	beforeEach(() => {
		vi.useRealTimers();
		vi.stubGlobal('XMLHttpRequest', FakeXhr);
		vi.spyOn(console, 'error').mockImplementation(() => undefined);
		requests.length = 0;
	});

	afterEach(() => {
		vi.unstubAllGlobals();
		vi.restoreAllMocks();
		document.body.replaceChildren();
	});

	/** Submits the form, answers with the status and body, and hands back what the visitor sees. */
	const refuse = async (status: number, body: string, html = FILE_FIELD) => {
		const submitted = submitForm(html);
		await settled();
		requests.at(-1)!.answer(status, body);
		await submitted.done;
		const input = submitted.form.querySelector<HTMLInputElement>(FILE_INPUT)!;
		return {...submitted, input, fieldError: submitted.form.querySelector('.fmdb-validation-error'), globalMessage: submitted.setMessage.mock.calls.at(-1)?.[0] as string | null};
	};

	it.each([
		['FMDB-019', 413, {field: 'document', fileName: REPORT, maxBytes: 2_621_440}, `The file "${REPORT}" is too large. The maximum size is 2.5 MB.`],
		['FMDB-020', 400, {field: 'document', maxFiles: 2}, 'Too many files. You can send 2 files at most.'],
		['FMDB-010', 400, {field: 'document', fileName: 'test.pdf.exe'}, 'The type of the file "test.pdf.exe" is not allowed. Allowed formats: ".pdf".'],
		// random bytes under the field's own extension: the content is refused, so the message names the file
		['FMDB-010', 400, {field: 'document', fileName: 'test.exe.pdf'}, 'The type of the file "test.exe.pdf" is not allowed. Allowed formats: ".pdf".'],
	])('shows %s under the file field, blocks it, focuses it, and puts no box above the form', async (code, status, upload, text) => {
		const {input, fieldError, setMessageType, onRefused} = await refuse(status, refusal(code, upload));

		expect(fieldError!.textContent).toBe(text);
		// the focus reads the message through aria-describedby: no live region on top of it
		expect(fieldError!.getAttribute('role')).toBeNull();
		expect(input.getAttribute('aria-describedby')).toBe(fieldError!.id);
		expect(input.getAttribute('aria-invalid')).toBe('true');
		expect(input.validationMessage).toBe(text);
		expect(onRefused).toHaveBeenCalledExactlyOnceWith(input);
		expect(setMessageType.mock.calls).toEqual([[null]]);
	});

	it('keeps the key of the refused file on the field, and logs the code the visitor does not see', async () => {
		const submitted = submitForm(FILE_FIELD);
		const input = submitted.form.querySelector<HTMLInputElement>(FILE_INPUT)!;
		const refused = new File(['big'], REPORT, {lastModified: 1});
		Object.defineProperty(input, 'files', {value: [refused, new File(['small'], 'other.pdf', {lastModified: 1})]});
		await settled();
		requests.at(-1)!.answer(413, refusal('FMDB-019', {field: 'document', fileName: REPORT, maxBytes: 1024}));
		await submitted.done;

		// the same name with other bytes is another file: selecting it lifts the refusal
		expect(refusedFileKeys(input)).toEqual([fileKey(refused)]);
		expect(console.error).toHaveBeenCalledWith('formidable submit error:', 'FMDB-019', expect.objectContaining({fileName: REPORT}), expect.anything());
	});

	it.each([
		['two selected files carry it: both are held', [REPORT, REPORT], 2],
		['no selected file carries it: nothing is held, and the console says so', ['other.pdf'], 0],
	])('keeps the refused name when %s', async (_case, names, held) => {
		const submitted = submitForm(FILE_FIELD);
		const input = submitted.form.querySelector<HTMLInputElement>(FILE_INPUT)!;
		Object.defineProperty(input, 'files', {value: names.map((name, i) => new File(['x'.repeat(i + 1)], name, {lastModified: 1}))});
		const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
		await settled();
		requests.at(-1)!.answer(400, refusal('FMDB-010', {field: 'document', fileName: REPORT}));
		await submitted.done;

		expect(refusedFileKeys(input)).toHaveLength(held);
		expect(warn).toHaveBeenCalledTimes(held === 0 ? 1 : 0);
	});

	it.each([
		['restricts nothing in the browser', '', undefined],
		['accepts no type', ' data-fmdb-allowed-formats=""', ''],
	])('tells the type sentence when the field %s', async (_case, attribute, allowedFormats) => {
		const fileType = vi.spyOn(labels.upload, 'fileType');
		const html = `<div class="fmdb-form-group" data-fmdb-node-name="document"><input type="file" name="document"${attribute}/></div>`;
		await refuse(400, refusal('FMDB-010', {field: 'document', fileName: 'x.exe'}), html);

		expect(fileType).toHaveBeenCalledExactlyOnceWith('x.exe', allowedFormats);
	});

	it.each([
		['FMDB-021', 400, {maxFiles: 10}, 'Too many files. You can send 10 files at most.'],
		['FMDB-003', 413, {maxBytes: 52_428_800}, 'The files are too large together. Send smaller or fewer files.'],
		['FMDB-022', 413, {maxParts: 1000}, TOO_MUCH_DATA],
		// a field the form does not show: the sentence goes above the form
		['FMDB-019', 413, {field: 'other', fileName: REPORT, maxBytes: 1024}, `The file "${REPORT}" is too large. The maximum size is 1 kB.`],
		['FMDB-020', 400, {field: 'other', maxFiles: 2}, 'Too many files. You can send 2 files at most.'],
		['FMDB-010', 400, {field: 'other', fileName: 'x.exe'}, 'The type of the file "x.exe" is not allowed.'],
		// a text value over the limit has no file name: no file message fits it
		['FMDB-019', 413, {field: 'email', maxBytes: 1024}, TOO_MUCH_DATA],
	])('shows %s above the form, with its own sentence and the code', async (code, status, upload, text) => {
		const {fieldError, globalMessage, setMessageType, onRefused} = await refuse(status, refusal(code, upload));

		expect(fieldError).toBeNull();
		expect(onRefused).not.toHaveBeenCalled();
		expect(setMessageType).toHaveBeenLastCalledWith('error');
		expect(textOf(globalMessage)).toContain(text);
		expect(globalMessage).toContain(`Code : ${code}`);
		expect(globalMessage).not.toContain('An error occurred');
	});

	it.each([
		['FMDB-007', 400, undefined],
		['FMDB-500', 500, undefined],
		['FMDB-099', 400, {field: 'document', fileName: REPORT, maxBytes: 1}],
		// a validation refusal of a text field carries no upload object
		['FMDB-010', 400, undefined],
		// an answer without the limit its sentence needs
		['FMDB-020', 400, {field: 'document'}],
	])('keeps the form\'s error message and the code for %s', async (code, status, upload) => {
		const {fieldError, globalMessage} = await refuse(status, refusal(code, upload));

		expect(fieldError).toBeNull();
		expect(globalMessage).toContain('An error occurred while submitting the form.');
		expect(globalMessage).toContain(`Code : ${code}`);
	});

	it('renders the file name the server echoes as text, under the field and above the form', async () => {
		const hostile = '<img src=x onerror="globalThis.pwned=1">.pdf';
		const onField = await refuse(413, refusal('FMDB-019', {field: 'document', fileName: hostile, maxBytes: 1024}));

		expect(onField.fieldError!.textContent).toBe(`The file "${hostile}" is too large. The maximum size is 1 kB.`);
		expect(onField.fieldError!.querySelector('img')).toBeNull();

		const above = await refuse(413, refusal('FMDB-019', {field: 'elsewhere', fileName: hostile, maxBytes: 1024}));
		const box = document.createElement('div');
		box.innerHTML = above.globalMessage!;

		expect(box.querySelector('img')).toBeNull();
		expect(box.textContent).toContain(`The file "${hostile}" is too large.`);
	});

	it('ignores an upload object of the wrong shape', async () => {
		const {fieldError, globalMessage} = await refuse(413, JSON.stringify({success: false, errorCode: 'FMDB-019', upload: {field: 7, fileName: ['x'], maxBytes: '1'}}));

		expect(fieldError).toBeNull();
		expect(globalMessage).toContain('An error occurred while submitting the form.');
	});
});
