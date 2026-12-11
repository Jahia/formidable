// @vitest-environment jsdom
import {afterEach, describe, expect, it, vi} from 'vitest';
import type {PageLogicSource} from '@jahia/formidable-library/logic-sources';
import {applyConditionalLogicVisibility, buildLogicStateHeader} from './conditionalLogic';
import {FORM_LOGIC_INVALIDATE_EVENT, forgetRegisteredLogicProviders, getLogicProvider, onLogicProviderRegistered} from './logicProviders';

/** A form with one field shown only when the registered source's `tier` matches the rule. */
const mount = (operator: string, value?: string, sourceType = 'acme:segment') => {
	const rule = JSON.stringify({sourceType, segment: 'tier', operator, value});
	document.body.innerHTML = `<form><div data-fmdb-node-name="companySize" data-fmdb-logics='${JSON.stringify([rule])}'></div></form>`;
	const form = document.querySelector('form')!;
	const field = form.querySelector<HTMLElement>('[data-fmdb-node-name="companySize"]')!;
	applyConditionalLogicVisibility(form);
	return {form, hidden: () => field.dataset.fmdbLogicHidden === 'true'};
};

/** The page half another module's script pushes, for a visitor whose segments are `state`. */
const segmentSource = (state: Record<string, string>, ready = true): PageLogicSource => ({
	id: 'acme:segment',
	configKey: 'segment',
	available: () => ready,
	read: ref => state[ref]
});

/** What another module's script does, whether Formidable's script ran before it or not. */
const push = (source: PageLogicSource) => {
	globalThis.formidableLogicSources ??= [];
	globalThis.formidableLogicSources.push(source);
};

const declaration = (form: HTMLFormElement) => {
	const header = buildLogicStateHeader(form);
	return header === null ? null : JSON.parse(atob(header));
};

afterEach(() => {
	forgetRegisteredLogicProviders();
	vi.restoreAllMocks();
});

describe('a source another module registers on the page', () => {
	it('shows the field when the source has the expected value', () => {
		push(segmentSource({tier: 'gold'}));
		expect(mount('equals', 'gold').hidden()).toBe(false);
	});

	it('hides the field when the source has another value', () => {
		push(segmentSource({tier: 'silver'}));
		expect(mount('equals', 'gold').hidden()).toBe(true);
	});

	it('reads a reference the source does not hold as absent', () => {
		push(segmentSource({}));
		expect(mount('notExists').hidden()).toBe(false);
	});

	it.each(['equals', 'notEquals', 'contains', 'exists', 'notExists'])(
		'keeps the field hidden with %s while the source is unavailable',
		operator => {
			push(segmentSource({tier: 'gold'}, false));
			expect(mount(operator, 'XX').hidden()).toBe(true);
		}
	);

	it.each(['equals', 'notEquals', 'exists', 'notExists'])(
		'keeps the field hidden with %s when no module registered the source',
		operator => {
			const {form, hidden} = mount(operator, 'gold');
			expect(hidden()).toBe(true);
			expect(form.querySelector<HTMLElement>('[data-fmdb-node-name]')!.dataset.fmdbLogicUnresolved).toBe('source:acme:segment');
			// nothing declared: the server hides the field too
			expect(declaration(form)).toBeNull();
		}
	);

	it('warns of a missing source only if it is still missing once the page has loaded', () => {
		const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
		const readyState = vi.spyOn(document, 'readyState', 'get').mockReturnValue('loading');
		mount('exists', undefined, 'acme:late');
		mount('exists', undefined, 'acme:gone');
		expect(warn).not.toHaveBeenCalled();

		push({id: 'acme:late', configKey: 'segment', read: () => 'gold'});
		readyState.mockReturnValue('complete');
		globalThis.dispatchEvent(new Event('load'));

		const warned = warn.mock.calls.map(([message]) => String(message));
		expect(warned.some(message => message.includes('source:acme:gone'))).toBe(true);
		expect(warned.some(message => message.includes('source:acme:late'))).toBe(false);
	});

	it('keeps the reference of a rule parsed before the source registered, and evaluates again on registration', async () => {
		const {form, hidden} = mount('equals', 'gold');
		expect(hidden()).toBe(true);
		const invalidated = vi.fn();
		document.addEventListener(FORM_LOGIC_INVALIDATE_EVENT, invalidated);

		push(segmentSource({tier: 'gold'}));
		await Promise.resolve();

		expect(invalidated).toHaveBeenCalledTimes(1);
		applyConditionalLogicVisibility(form);
		expect(hidden()).toBe(false);
		document.removeEventListener(FORM_LOGIC_INVALIDATE_EVENT, invalidated);
	});

	it('keeps the field hidden when the source throws, whatever the operator', () => {
		push({id: 'acme:segment', configKey: 'segment', available: () => true, read: () => {
			throw new Error('broken');
		}});
		expect(mount('exists').hidden()).toBe(true);
		// read as "absent", a broken script would show this one
		expect(mount('notExists').hidden()).toBe(true);
	});

	it('keeps the field hidden when the availability check throws', () => {
		push({id: 'acme:segment', configKey: 'segment', available: () => {
			throw new Error('broken');
		}, read: () => 'gold'});
		expect(mount('notExists').hidden()).toBe(true);
	});

	it('declares nothing for a reference whose read throws, so the server fails its rule closed', () => {
		push({id: 'acme:segment', configKey: 'segment', available: () => true, read: () => {
			throw new Error('broken');
		}});
		expect(declaration(mount('notExists').form)).toEqual({v: 1, providers: {'acme:segment': {}}});
	});

	it('declares the value the browser read, and an absent reference as null', () => {
		const state: Record<string, string> = {tier: 'gold'};
		push(segmentSource(state));
		expect(declaration(mount('equals', 'gold').form)).toEqual({v: 1, providers: {'acme:segment': {tier: 'gold'}}});

		delete state.tier;
		expect(declaration(mount('equals', 'gold').form)).toEqual({v: 1, providers: {'acme:segment': {tier: null}}});
	});

	it('declares nothing for an unavailable source, so the server fails its rules closed', () => {
		push(segmentSource({tier: 'gold'}, false));
		expect(declaration(mount('notExists').form)).toBeNull();
	});
});

describe('the registration of a page source', () => {
	afterEach(() => forgetRegisteredLogicProviders());

	it('asks for one evaluation per batch of registrations, once the registering code has run', async () => {
		push(segmentSource({}));
		push({id: 'acme:tier', configKey: 'tier', read: () => undefined});
		const invalidated = vi.fn();
		const registered = vi.fn();
		document.addEventListener(FORM_LOGIC_INVALIDATE_EVENT, invalidated);
		onLogicProviderRegistered(registered);

		// what was pushed before the form came up registers during its first evaluation
		mount('exists');
		expect(invalidated).not.toHaveBeenCalled();
		await Promise.resolve();

		expect(invalidated).toHaveBeenCalledTimes(1);
		expect(registered).toHaveBeenCalledTimes(1);
		document.removeEventListener(FORM_LOGIC_INVALIDATE_EVENT, invalidated);
	});

	it('logs the first throw of a source, and only the first', () => {
		const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
		push({id: 'acme:segment', configKey: 'segment', available: () => true, read: () => {
			throw new Error('broken');
		}});
		mount('exists');
		mount('exists');

		expect(warn.mock.calls.filter(([message]) => String(message).includes('"acme:segment" threw'))).toHaveLength(1);
	});

	it('keeps a throw of the source\'s unsubscribe function from reaching the form', () => {
		vi.spyOn(console, 'warn').mockImplementation(() => undefined);
		push({id: 'acme:segment', configKey: 'segment', read: () => undefined, subscribe: () => () => {
			throw new Error('broken');
		}});
		mount('exists');

		const unsubscribe = getLogicProvider('acme:segment')!.subscribe!(['tier'], () => undefined);
		expect(() => unsubscribe()).not.toThrow();
	});

	it.each([
		['an id without its module', {id: 'segment', configKey: 'segment', read: () => undefined}],
		['a shared rule key as config key', {id: 'acme:segment', configKey: 'value', read: () => undefined}],
		['the config key of a built-in', {id: 'acme:segment', configKey: 'cookie', read: () => undefined}],
		['no read function', {id: 'acme:segment', configKey: 'segment'} as unknown as PageLogicSource]
	])('ignores %s', (_case, source) => {
		vi.spyOn(console, 'warn').mockImplementation(() => undefined);
		mount('exists');
		push(source);

		expect(getLogicProvider(source.id)).toBeUndefined();
	});

	it('keeps the first registration of an id', () => {
		mount('exists');
		push(segmentSource({tier: 'gold'}));
		push(segmentSource({tier: 'silver'}));

		expect(getLogicProvider('acme:segment')!.read('tier')).toBe('gold');
	});

	it('never lets a source take a built-in id', () => {
		vi.spyOn(console, 'warn').mockImplementation(() => undefined);
		mount('exists');
		push({id: 'cookie', configKey: 'crumb', read: () => 'x'});

		expect(getLogicProvider('cookie')!.configKey).toBe('cookie');
	});
});

/** A rule shown on the target as long as its source is not empty, sourced on the field `password` (node `pw-1`). */
const RULE = JSON.stringify([{logicId: 'l1', sourceFieldName: 'password', sourceNodeId: 'pw-1', operator: 'isNotEmpty'}]);

/** A form holding a filled source field and the target its rule drives; `sourceAttributes` mark the source's wrapper. */
const formWith = (sourceAttributes: string, rule = RULE): HTMLFormElement => {
	document.body.innerHTML = `<form>
		<div data-fmdb-node-name="password" data-fmdb-node-id="pw-1" ${sourceAttributes}><input type="text" name="password" value="S3cret!pw"/></div>
		<div id="target" data-fmdb-node-name="welcome" data-fmdb-node-id="t-1" data-fmdb-logics='${rule}'><input name="welcome"/></div>
	</form>`;
	return document.querySelector('form')!;
};

const target = () => document.querySelector<HTMLElement>('#target')!;

describe('applyConditionalLogicVisibility on a rule sourced on a sensitive field', () => {
	afterEach(() => {
		document.body.replaceChildren();
	});

	it('shows the target of a rule satisfied by a field that is not sensitive', () => {
		applyConditionalLogicVisibility(formWith(''));

		expect(target().dataset.fmdbLogicHidden).toBe('false');
	});

	it('hides the target, as the server does with a broken source, however the rule finds the field', () => {
		// by the stored id
		applyConditionalLogicVisibility(formWith('data-fmdb-sensitive="true"'));
		expect(target().dataset.fmdbLogicHidden).toBe('true');
		expect(target().querySelector('input')!.disabled).toBe(true);

		// by the name, the server render having left the rule unbound
		const unbound = JSON.stringify([{logicId: 'l1', sourceFieldName: 'password', operator: 'isNotEmpty'}]);
		applyConditionalLogicVisibility(formWith('data-fmdb-sensitive="true"', unbound));
		expect(target().dataset.fmdbLogicHidden).toBe('true');
	});
});

/** Shown when the amount is over 3,000,000, and, as a second rule, when a change of situation is coming. */
const AMOUNT_OVER_3M = {logicId: 'l1', sourceFieldName: 'amount', sourceNodeId: 'a-1', operator: 'gt', value: '3000000'};
const CHANGE_COMING = {logicId: 'l2', sourceFieldName: 'change', sourceNodeId: 'c-1', operator: 'equals', value: 'yes'};
/** A date interval from "today" to a past day: the submission day empties it. */
const EMPTIED_INTERVAL = {logicId: 'l3', sourceFieldName: 'start', sourceNodeId: 's-1', operator: 'between', valueKind: 'date', values: ['today', '2020-01-01']};
const UNKNOWN_SOURCE = {logicId: 'l4', sourceType: 'acme:unknown', segment: 'tier', operator: 'equals', value: 'gold'};

/** A form whose step 2 carries `rules` combined with `match`, and whose sources hold `amount`, `change` and `start`. */
const stepForm = (rules: object[], match: string | undefined, amount: string, change: string): HTMLFormElement => {
	const matchAttribute = match === undefined ? '' : `data-fmdb-logics-match="${match}"`;
	document.body.innerHTML = `<form>
		<div data-fmdb-node-name="amount" data-fmdb-node-id="a-1"><input type="text" name="amount" value="${amount}"/></div>
		<div data-fmdb-node-name="change" data-fmdb-node-id="c-1"><input type="text" name="change" value="${change}"/></div>
		<div data-fmdb-node-name="start" data-fmdb-node-id="s-1"><input type="text" name="start" value="2026-12-07"/></div>
		<div id="target" data-fmdb-node-name="step2" data-fmdb-node-id="t-1" ${matchAttribute} data-fmdb-logics='${JSON.stringify(rules.map(rule => JSON.stringify(rule)))}'><input name="welcome"/></div>
	</form>`;
	return document.querySelector('form')!;
};

const shown = (form: HTMLFormElement) => {
	applyConditionalLogicVisibility(form);
	return target().dataset.fmdbLogicHidden === 'false';
};

describe('applyConditionalLogicVisibility with logicsMatch = any', () => {
	afterEach(() => {
		document.body.replaceChildren();
	});

	it('shows the element when one rule matches, and hides it when none does', () => {
		const rules = [AMOUNT_OVER_3M, CHANGE_COMING];

		expect(shown(stepForm(rules, 'any', '5000000', 'no'))).toBe(true);
		expect(shown(stepForm(rules, 'any', '1000000', 'yes'))).toBe(true);
		expect(shown(stepForm(rules, 'any', '1000000', 'no'))).toBe(false);
	});

	it('combines the rules with all when the element has no mode or an unknown one', () => {
		const rules = [AMOUNT_OVER_3M, CHANGE_COMING];

		expect(shown(stepForm(rules, undefined, '5000000', 'no'))).toBe(false);
		expect(shown(stepForm(rules, 'all', '5000000', 'no'))).toBe(false);
		expect(shown(stepForm(rules, 'none', '5000000', 'no'))).toBe(false);
		expect(shown(stepForm(rules, 'ANY', '5000000', 'no'))).toBe(false);
		expect(shown(stepForm(rules, 'all', '5000000', 'yes'))).toBe(true);
	});

	it('leaves an interval emptied by the submission day out of the verdict', () => {
		vi.useFakeTimers({toFake: ['Date']});
		vi.setSystemTime(new Date(2026, 11, 7, 12));
		try {
			expect(shown(stepForm([EMPTIED_INTERVAL, AMOUNT_OVER_3M], 'any', '1000000', 'no'))).toBe(false);
			expect(shown(stepForm([EMPTIED_INTERVAL, AMOUNT_OVER_3M], 'any', '5000000', 'no'))).toBe(true);
			expect(shown(stepForm([EMPTIED_INTERVAL], 'any', '1000000', 'no'))).toBe(true);
			expect(shown(stepForm([EMPTIED_INTERVAL, AMOUNT_OVER_3M], 'all', '5000000', 'no'))).toBe(true);
		} finally {
			vi.useRealTimers();
		}
	});

	it('keeps an element hidden when its only rule cannot be evaluated, and shows it on a match beside one', () => {
		vi.spyOn(console, 'warn').mockImplementation(() => undefined);

		expect(shown(stepForm([UNKNOWN_SOURCE], 'any', '5000000', 'yes'))).toBe(false);
		expect(target().dataset.fmdbLogicUnresolved).toBe('source:acme:unknown');
		expect(shown(stepForm([UNKNOWN_SOURCE, AMOUNT_OVER_3M], 'any', '5000000', 'no'))).toBe(true);
	});
});
