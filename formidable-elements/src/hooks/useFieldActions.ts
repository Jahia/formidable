import {type RefObject, useEffect, useRef, useState} from 'react';
import {clearAllFieldWarnings, clearFieldChecking, clearFieldError, showFieldChecking} from '~/utils/validationUtils';
import {
	clearFieldActionValidity,
	FIELD_ACTION_VALIDITY_EVENT,
	type FieldControls,
	type FieldMessage,
	fieldActionRefusalsIn,
	fieldControlsIn,
	type FormControl,
	parseFieldMessages,
	showFieldMessages,
} from '~/utils/fieldActionMessages';
import {isSecretControl} from '~/utils/sensitiveFields';

/**
 * The marker the element wrapper carries when the field has actions: `blur` when the engine is to be
 * asked as the visitor leaves the field, `submit` when every check waits for the submission. Absent,
 * the field has no action and is never asked about (docs/architecture/field-actions.md, "The browser").
 */
export const FIELD_ACTION_MARKER = 'data-fmdb-field-action';
/** On the wrapper while a check is in flight; aria-busy says the same to assistive technology. */
export const PENDING_CLASS = 'fmdb-field-action-pending';
/** A check that takes longer is treated as unanswered: the visitor is never held, the pipeline judges anyway. */
const REQUEST_TIMEOUT_MS = 10_000;

/** What the engine's pre-check endpoint answers a call about one value. */
interface Answer {
	verdict: 'accept' | 'advice' | 'reject';
	messages: FieldMessage[];
}

/** The outcome of one check of a field: every value asked about, the answers merged. */
export interface FieldVerdict {
	rejected: boolean;
	messages: FieldMessage[];
}

interface UseFieldActionsOptions {
	formRef: RefObject<HTMLFormElement | null>;
	/** The engine's endpoint for this form and language, from the server; undefined = never ask. */
	fieldActionUrl?: string;
	/** Off in edit mode: the rules describe the visitor experience, so they never run while the form is authored. */
	enabled: boolean;
	labels: {
		/** Under a field while a check runs: what the form is waiting for. */
		checking: string;
	};
}

interface UseFieldActionsReturn {
	/**
	 * Asks the engine about every field with actions under `root` — the form before the submission is
	 * sent, a step before the visitor leaves it — with the submit trigger: the blur-checked ones again
	 * (the engine's verdict cache makes that free) and the submit-only ones for the first time; a check
	 * still in flight is superseded, so the answer is awaited, not raced. Resolves with the control of the
	 * first refused field, its message shown, for the island to bring on screen and focus; null otherwise:
	 * warnings are shown and the visitor goes on, and a check that could not be asked blocks nothing, the
	 * pipeline being the authority.
	 */
	settleFieldActions: (root: HTMLElement) => Promise<FormControl | null>;
	/**
	 * The controls carrying a refusal the field actions drew, on screen — whichever path drew it, the
	 * pre-check or a refused submission — and that the browser validates: a field logic holds hidden
	 * counts for nothing. The island keeps Submit disabled while any stands, and Next while the current
	 * step holds one: a click would only meet the refusal again.
	 */
	refusedControls: FormControl[];
}

const isFormControl = (target: EventTarget | null): target is FormControl =>
	target instanceof HTMLInputElement || target instanceof HTMLSelectElement || target instanceof HTMLTextAreaElement;

const NEVER_ASKED_TYPES = new Set(['file', 'button', 'submit', 'reset', 'image']);

const wrapperOf = (control: Element): HTMLElement | null => control.closest<HTMLElement>(`[${FIELD_ACTION_MARKER}]`);

// Every field has this wrapper, field action or not: a refused submission (FMDB-018) anchors errors on any field.
const FIELD_WRAPPER = '[data-fmdb-node-name]';

const fieldWrapperOf = (control: Element): HTMLElement | null => control.closest<HTMLElement>(FIELD_WRAPPER);

// The root itself counts: a screen of One-at-a-time is the field's own wrapper, not a step around it.
const wrappersOf = (root: HTMLElement): HTMLElement[] => [
	...(root.hasAttribute(FIELD_ACTION_MARKER) ? [root] : []),
	...Array.from(root.querySelectorAll<HTMLElement>(`[${FIELD_ACTION_MARKER}]`))
];

/** A field conditional logic holds hidden is not asked about: the pipeline skips it too. */
const isAskable = (wrapper: HTMLElement): boolean => wrapper.dataset.fmdbLogicHidden !== 'true';

/** The field's controls — the named ones for the value, the anchor for the visitor — or null on a wrapper without a name. */
const controlsOfWrapper = (wrapper: HTMLElement): FieldControls | null => {
	const field = wrapper.dataset.fmdbNodeName;
	return field ? fieldControlsIn(wrapper, field) : null;
};

const anchorOf = (controls: FieldControls): FormControl | undefined => controls.anchor ?? controls.named[0];

/**
 * The values the field would submit right now, blank ones dropped: one per selected option or checked
 * box, the checked radio's, the control's otherwise. Each is asked about on its own — the engine judges
 * one value per call — and a value repeated is asked once. A secret is asked about as typed, untrimmed:
 * the server judges the raw value at the submission.
 */
/** The value a control gives: trimmed, but a secret as it was typed — the server judges the raw value. */
const submittedValueOf = (control: FormControl): string => {
	const value = control.value.trim();
	return value && isSecretControl(control) ? control.value : value;
};

export const valuesOf = (controls: FormControl[]): string[] => {
	const values = new Set<string>();
	for (const control of controls) {
		if (control.disabled) continue;
		if (control instanceof HTMLSelectElement) {
			Array.from(control.selectedOptions).forEach(option => values.add(option.value.trim()));
			continue;
		}
		if (control instanceof HTMLInputElement) {
			if (NEVER_ASKED_TYPES.has(control.type)) continue;
			if ((control.type === 'radio' || control.type === 'checkbox') && !control.checked) continue;
		}
		values.add(submittedValueOf(control));
	}
	values.delete('');
	return Array.from(values);
};

/**
 * The moment a blur check runs for a control: `change` for the choice controls (a select, a radio, a
 * box — leaving them says nothing), `focusout` for the others (`blur` does not bubble). One of the two,
 * never both, so a text field is asked once when the visitor leaves it.
 */
const asksOn = (control: FormControl, eventType: string): boolean => {
	const choice = control instanceof HTMLSelectElement
		|| (control instanceof HTMLInputElement && (control.type === 'radio' || control.type === 'checkbox'));
	return choice ? eventType === 'change' : eventType === 'focusout';
};

/**
 * The field while a check runs, and once it is over: the class and aria-busy on the wrapper, and under
 * the field the line saying what the form waits for — the visitor sees which field it is, at blur and
 * before a submission or the next step.
 */
const setPending = (wrapper: HTMLElement, controls: FieldControls, pending: boolean, checkingLabel: string): void => {
	wrapper.classList.toggle(PENDING_CLASS, pending);
	const anchor = anchorOf(controls);
	if (pending) {
		wrapper.setAttribute('aria-busy', 'true');
		if (anchor) showFieldChecking(anchor, checkingLabel);
	} else {
		wrapper.removeAttribute('aria-busy');
		if (anchor) clearFieldChecking(anchor);
	}
};

export function useFieldActions({formRef, fieldActionUrl, enabled, labels}: UseFieldActionsOptions): UseFieldActionsReturn {
	// Per field, the number of the latest check: an answer to an older one is dropped, so a visitor
	// who leaves a field twice quickly never sees the first value's verdict shown for the second.
	const sequencesRef = useRef(new Map<string, number>());
	// One console line per status: the pre-check is a courtesy, its failure is not the visitor's business.
	const warnedRef = useRef(new Set<number>());
	const [refusedControls, setRefusedControls] = useState<FormControl[]>([]);

	/**
	 * One value to the engine, null when it could not answer — a network error, a timeout, any status
	 * but a 2xx (401 members only, 404 disabled or unknown, 429 rate limit, 5xx) or a body that is not
	 * an answer. XHR rather than fetch: Jahia's CSRFGuard integrates with XMLHttpRequest, as the
	 * submission's own request notes.
	 */
	const ask = (body: {field: string; value: string; trigger: 'blur' | 'submit'}): Promise<Answer | null> =>
		new Promise(resolve => {
			const xhr = new XMLHttpRequest();
			xhr.open('POST', fieldActionUrl!, true);
			xhr.setRequestHeader('Content-Type', 'application/json');
			xhr.withCredentials = true;
			xhr.timeout = REQUEST_TIMEOUT_MS;
			xhr.onload = () => {
				if (xhr.status < 200 || xhr.status >= 300) {
					if (!warnedRef.current.has(xhr.status)) {
						warnedRef.current.add(xhr.status);
						console.warn(`[Formidable] The field check answered ${xhr.status}; the value will be checked at submission.`);
					}
					resolve(null);
					return;
				}
				try {
					const parsed = JSON.parse(xhr.responseText) as {verdict?: unknown};
					const verdict = parsed.verdict;
					resolve(verdict === 'accept' || verdict === 'advice' || verdict === 'reject'
						? {verdict, messages: parseFieldMessages(parsed)}
						: null);
				} catch {
					resolve(null);
				}
			};
			xhr.onerror = () => resolve(null);
			xhr.ontimeout = () => resolve(null);
			xhr.send(JSON.stringify(body));
		});

	/**
	 * Checks one field: every value it holds, in parallel; the answers merged — any refusal refuses,
	 * else any message advises, else the field is accepted — and shown under the field. Null when the
	 * check was superseded by a later one for the same field, or when no value could be asked about.
	 */
	const check = async (wrapper: HTMLElement, trigger: 'blur' | 'submit'): Promise<FieldVerdict | null> => {
		const field = wrapper.dataset.fmdbNodeName;
		const controls = controlsOfWrapper(wrapper);
		if (!field || !controls) return null;
		const sequence = (sequencesRef.current.get(field) ?? 0) + 1;
		sequencesRef.current.set(field, sequence);
		const values = valuesOf(controls.named);
		if (values.length === 0) {
			// an unanswered field says nothing to check: whatever it showed is gone, a check in flight included
			setPending(wrapper, controls, false, labels.checking);
			showFieldMessages(controls, []);
			return {rejected: false, messages: []};
		}
		setPending(wrapper, controls, true, labels.checking);
		const answers = await Promise.all(values.map(value => ask({field, value, trigger})));
		if (sequencesRef.current.get(field) !== sequence) {
			// a later check owns the field now, its pending state included
			return null;
		}
		setPending(wrapper, controls, false, labels.checking);
		if (answers.every(answer => answer === null)) {
			// could not ask: nothing shown, nothing blocked
			return null;
		}
		const messages = answers.flatMap(answer => answer?.messages ?? []);
		const rejected = answers.some(answer => answer?.verdict === 'reject');
		showFieldMessages(controls, messages);
		return {rejected, messages};
	};

	useEffect(() => {
		const form = formRef.current;
		if (!form || !enabled || !fieldActionUrl) return;

		const onLeave = (event: Event) => {
			const control = event.target;
			if (!isFormControl(control) || control.disabled || !asksOn(control, event.type)) return;
			const wrapper = wrapperOf(control);
			if (!wrapper || !isAskable(wrapper) || wrapper.dataset.fmdbFieldAction !== 'blur') return;
			void check(wrapper, 'blur');
		};

		// Typing lifts a refusal — the field actions' own validity, nothing another client set — and the
		// error it drew once the control is valid again, as the constraint client does for its own; a
		// constraint still failing keeps its message. The next leave re-checks; a warning stays until the
		// next answer. Any field: a refused submission anchors on fields with no field action too.
		const onInput = (event: Event) => {
			const control = event.target;
			if (!isFormControl(control)) return;
			const wrapper = fieldWrapperOf(control);
			const controls = wrapper && controlsOfWrapper(wrapper);
			if (!controls) return;
			clearFieldActionValidity(controls);
			const anchor = anchorOf(controls);
			if (anchor?.validity.valid) clearFieldError(anchor);
		};

		// The browser's reset restores the values but not a customValidity, nor what was drawn: every
		// verdict goes, the fields' own errors included (useCustomFormValidation clears them too, on the
		// same event — this hook does not rely on it). A check still in flight is superseded, not
		// forgotten: its answer must not land on the value typed after the reset.
		const onReset = () => {
			sequencesRef.current.forEach((sequence, field) => sequencesRef.current.set(field, sequence + 1));
			for (const wrapper of Array.from(form.querySelectorAll<HTMLElement>(FIELD_WRAPPER))) {
				const controls = controlsOfWrapper(wrapper);
				if (!controls) continue;
				setPending(wrapper, controls, false, labels.checking);
				clearFieldActionValidity(controls);
				const anchor = anchorOf(controls);
				if (anchor) clearFieldError(anchor);
			}
			clearAllFieldWarnings(form);
		};

		// Every write and lift of a refusal announces itself on the form, whichever code did it — this
		// hook, the refused submission's anchoring, a reset: the buttons read the refusals from the DOM then.
		const onValidity = () => setRefusedControls(fieldActionRefusalsIn(form));
		// Conditional logic disables and enables controls on the same input and change events, announcing
		// nothing: a refusal on a field logic just hid must stop counting (the pipeline skips the field), and
		// one on a field logic just showed again must count. Read after the event's other listeners ran.
		const afterLogic = () => queueMicrotask(() => setRefusedControls(fieldActionRefusalsIn(form)));

		form.addEventListener('focusout', onLeave);
		form.addEventListener('change', onLeave);
		form.addEventListener('input', onInput);
		form.addEventListener('reset', onReset);
		form.addEventListener(FIELD_ACTION_VALIDITY_EVENT, onValidity);
		form.addEventListener('input', afterLogic);
		form.addEventListener('change', afterLogic);

		return () => {
			form.removeEventListener('focusout', onLeave);
			form.removeEventListener('change', onLeave);
			form.removeEventListener('input', onInput);
			form.removeEventListener('reset', onReset);
			form.removeEventListener(FIELD_ACTION_VALIDITY_EVENT, onValidity);
			form.removeEventListener('input', afterLogic);
			form.removeEventListener('change', afterLogic);
		};
	}, [formRef, enabled, fieldActionUrl]);

	const settleFieldActions = async (root: HTMLElement): Promise<FormControl | null> => {
		if (!enabled || !fieldActionUrl) return null;
		const wrappers = wrappersOf(root).filter(isAskable);
		const verdicts = await Promise.all(wrappers.map(wrapper => check(wrapper, 'submit')));
		const refused = wrappers.find((_, index) => verdicts[index]?.rejected);
		const controls = refused && controlsOfWrapper(refused);
		return controls ? anchorOf(controls) ?? null : null;
	};

	return {settleFieldActions, refusedControls};
}
