import {afterEach, describe, expect, it, vi} from 'vitest';
import {acquireSources, failureOf, fetchSources, forgetSources, NoFormAboveError, RELEASE_GRACE_MS, releaseSources, sharedSourcesView} from './sources';
import type {SourcesInput, SourcesLoad} from './sources';

const input: SourcesInput = {path: '/sites/s/contents/forms/f/fields/city', workspace: 'EDIT', language: 'en', defaultLanguage: 'en'};

const field = (name: string, type: string, flags: Record<string, boolean | undefined> = {}) => ({
	uuid: `u-${name}`,
	workspace: 'EDIT',
	name,
	path: `/sites/s/contents/forms/f/fields/${name}`,
	displayName: name,
	primaryNodeType: {name: type},
	properties: [{name: 'fieldKey', value: `k-${name}`}],
	defaultProperties: [],
	isSourceCandidate: true,
	...flags
});

const answer = (nodeByPath: unknown) => ({data: {jcr: {nodeByPath}}});

describe('fetchSources', () => {
	it('reads the field, its rule references and the sources before it in one request', async () => {
		const post = vi.fn().mockResolvedValue(answer({
			...field('city', 'fmdb:inputText', {isTextField: true}),
			descendant: {children: {nodes: [
				{uuid: 'l1', workspace: 'EDIT', name: 'rule-1', path: '/x/logicsSrc/rule-1', property: {refNode: {name: 'country', uuid: 'u-country'}}}
			]}},
			ancestors: [{
				uuid: 'u-form', workspace: 'EDIT', name: 'f', path: '/sites/s/contents/forms/f', primaryNodeType: {name: 'fmdb:form'},
				descendants: {nodes: [
					field('country', 'fmdb:select', {isChoiceField: true}),
					field('city', 'fmdb:inputText', {isTextField: true}),
					// After the field: never a source of it
					field('zip', 'fmdb:inputText', {isTextField: true})
				]}
			}]
		}));

		const load = await fetchSources(input, post);

		expect(post).toHaveBeenCalledTimes(1);
		expect(post.mock.calls[0][1]).toEqual(input);
		expect(load.sources.map(source => source.id)).toEqual(['u-country']);
		expect(load.logicIdToSource.get('rule-1')).toEqual({name: 'country', uuid: 'u-country'});
	});

	it('reads the modules of the field\'s site, which decide the providers offered, and none when the answer has no site', async () => {
		const form = {uuid: 'u-form', workspace: 'EDIT', name: 'f', path: '/sites/s/contents/forms/f', primaryNodeType: {name: 'fmdb:form'}, descendants: {nodes: []}};
		const withSite = vi.fn().mockResolvedValue(answer({
			...field('city', 'fmdb:inputText'),
			site: {installedModules: ['formidable-elements', 'acme-segments']},
			ancestors: [form]
		}));
		const withoutSite = vi.fn().mockResolvedValue(answer({...field('city', 'fmdb:inputText'), ancestors: [form]}));

		expect((await fetchSources(input, withSite)).installedModules).toEqual(['formidable-elements', 'acme-segments']);
		expect((await fetchSources(input, withoutSite)).installedModules).toEqual([]);
	});

	it('never offers a sensitive field as a source, even one whose type also declares a value kind', async () => {
		const post = vi.fn().mockResolvedValue(answer({
			...field('greeting', 'fmdb:inputText', {isTextField: true}),
			ancestors: [{
				uuid: 'u-form', workspace: 'EDIT', name: 'f', path: '/sites/s/contents/forms/f', primaryNodeType: {name: 'fmdb:form'},
				descendants: {nodes: [
					field('email', 'fmdb:inputEmail', {isTextField: true}),
					field('password', 'fmdbext:password', {isSensitiveField: true}),
					// a third-party type declaring the forbidden pair: sensitive wins
					field('pin', 'acme:pin', {isSensitiveField: true, isTextField: true}),
					field('greeting', 'fmdb:inputText', {isTextField: true})
				]}
			}]
		}));

		const load = await fetchSources(input, post);

		expect(post.mock.calls[0][0]).toContain('isSensitiveField: isNodeType(type: {types: ["fmdbmix:sensitiveField"]})');
		expect(load.sources.map(source => source.name)).toEqual(['email']);
	});

	it('offers the fields before a content item, and never a content item as a source', async () => {
		const content = {isSourceCandidate: false};
		const post = vi.fn().mockResolvedValue(answer({
			...field('help', 'fmdb:richText', content),
			ancestors: [{
				uuid: 'u-form', workspace: 'EDIT', name: 'f', path: '/sites/s/contents/forms/f', primaryNodeType: {name: 'fmdb:form'},
				descendants: {nodes: [
					field('fields', 'fmdb:fieldList', content),
					field('intro', 'fmdb:richText', content),
					// a content type of another module that also declares a value kind: still no source
					field('score', 'acme:score', {...content, isNumberField: true}),
					field('country', 'fmdb:select', {isChoiceField: true}),
					// no flag in the answer: not a source either
					field('street', 'fmdb:inputText', {isTextField: true, isSourceCandidate: undefined}),
					field('help', 'fmdb:richText', content),
					field('zip', 'fmdb:inputText', {isTextField: true})
				]}
			}]
		}));

		const load = await fetchSources({...input, path: '/sites/s/contents/forms/f/fields/help'}, post);

		// the tree holds every node with rules, so the edited content item is found in it
		expect(post.mock.calls[0][0]).toContain('typesFilter: {types: ["fmdbmix:formLogicElement"]}');
		expect(post.mock.calls[0][0]).toContain('isSourceCandidate: isNodeType(type: {types: ["fmdbmix:formElement", "fmdbmix:formStep"], multi: ANY})');
		expect(load.sources.map(source => source.id)).toEqual(['u-country']);
	});

	it('fails when no form stands above the field, with an error of its own', async () => {
		const noRoot = vi.fn().mockResolvedValue(answer({...field('orphan', 'fmdb:inputText'), ancestors: [], formRootFlags: [{isFormRoot: false}]}));

		await expect(fetchSources(input, noRoot)).rejects.toThrow(NoFormAboveError);
	});

	it('fails with a plain error, not as outside a form, when the answer holds no form root flags', async () => {
		const post = vi.fn().mockResolvedValue(answer({...field('orphan', 'fmdb:inputText'), ancestors: []}));

		const failure = fetchSources(input, post);
		await expect(failure).rejects.toThrow('no form root flags');
		await expect(failure).rejects.not.toThrow(NoFormAboveError);
	});

	it('fails with a plain error, not as outside a form, under a form root of another module', async () => {
		const post = vi.fn().mockResolvedValue(answer({
			...field('city', 'fmdb:inputText'),
			ancestors: [],
			formRootFlags: [{isFormRoot: false}, {isFormRoot: true}, {isFormRoot: false}]
		}));

		const failure = fetchSources(input, post);
		await expect(failure).rejects.toThrow('no fmdb:form');
		await expect(failure).rejects.not.toThrow(NoFormAboveError);
		expect(post.mock.calls[0][0]).toContain('formRootFlags: ancestors {');
		expect(post.mock.calls[0][0]).toContain('isFormRoot: isNodeType(type: {types: ["fmdbmix:formRoot"]})');
	});

	it('fails on a path that names no node, with a plain error', async () => {
		const post = vi.fn().mockResolvedValue(answer(null));

		const failure = fetchSources(input, post);
		await expect(failure).rejects.toThrow('no node at');
		await expect(failure).rejects.not.toThrow(NoFormAboveError);
	});

	it('surfaces a GraphQL error instead of an empty list', async () => {
		const post = vi.fn().mockResolvedValue({errors: [{message: 'boom'}]});

		await expect(fetchSources(input, post)).rejects.toThrow('boom');
	});
});

describe('acquireSources / releaseSources', () => {
	const result: SourcesLoad = {sources: [], logicIdToSource: new Map(), installedModules: []};

	afterEach(() => {
		forgetSources();
		vi.useRealTimers();
	});

	it('shares one load between the rule rows of a field', async () => {
		const load = vi.fn().mockResolvedValue(result);

		const first = acquireSources(input, load);
		const second = acquireSources(input, load);
		const third = acquireSources(input, load);

		expect(load).toHaveBeenCalledTimes(1);
		expect(await first).toBe(result);
		expect(await second).toBe(result);
		expect(await third).toBe(result);
	});

	it('keeps the load through the remount storm of an added rule, and forgets it once the editor is closed', () => {
		vi.useFakeTimers();
		const load = vi.fn().mockResolvedValue(result);

		// The editor remounts every row when a rule is added: released, then acquired again at once.
		acquireSources(input, load);
		releaseSources(input);
		acquireSources(input, load);
		vi.advanceTimersByTime(RELEASE_GRACE_MS * 2);
		expect(load).toHaveBeenCalledTimes(1);

		// The editor closes: the last row releases, nobody comes back within the grace.
		releaseSources(input);
		vi.advanceTimersByTime(RELEASE_GRACE_MS + 1);
		acquireSources(input, load);
		expect(load).toHaveBeenCalledTimes(2);
	});

	it('does not keep a failed load', async () => {
		const load = vi.fn().mockRejectedValueOnce(new Error('down')).mockResolvedValue(result);

		await expect(acquireSources(input, load)).rejects.toThrow('down');
		await Promise.resolve();
		await expect(acquireSources(input, load)).resolves.toBe(result);
		expect(load).toHaveBeenCalledTimes(2);
	});
});

describe('failureOf', () => {
	it('reads a node outside any form apart from a failed request', () => {
		expect(failureOf(new NoFormAboveError('/sites/s/home/notice'))).toBe('outsideForm');
		expect(failureOf(new Error('the form above /x is no fmdb:form'))).toBe('loadError');
		expect(failureOf(new Error('GraphQL answered 500'))).toBe('loadError');
		expect(failureOf('not an error')).toBe('loadError');
	});
});

describe('sharedSourcesView', () => {
	const held = {key: 'EDIT|/sites/s/contents/forms/f/fields/city|en|en', sources: [], logicIdToSource: new Map(), installedModules: [], failure: null};

	it('says what prevents a list, then loads, then shows the load it holds', () => {
		expect(sharedSourcesView(null, null)).toMatchObject({loading: false, errorKey: 'conditionalLogic.unresolvedContext'});
		expect(sharedSourcesView(input, null)).toMatchObject({loading: true, errorKey: null});
		expect(sharedSourcesView(input, held)).toMatchObject({loading: false, errorKey: null, sources: held.sources});
	});

	it('keeps loading while the held load is another field\'s, and reports a failed one', () => {
		expect(sharedSourcesView({...input, path: '/sites/s/contents/forms/f/fields/zip'}, held).loading).toBe(true);
		expect(sharedSourcesView(input, {...held, failure: 'loadError'})).toMatchObject({loading: false, errorKey: 'conditionalLogic.loadError'});
		expect(sharedSourcesView(input, {...held, failure: 'outsideForm'})).toMatchObject({loading: false, errorKey: 'conditionalLogic.outsideForm'});
	});
});
