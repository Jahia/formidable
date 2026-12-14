import {beforeEach, describe, expect, it, vi} from 'vitest';
import type {SharedSources} from './sources';
import type {SelectorProps} from './ConditionalLogic.types';

/**
 * The rule row called as a plain function: React, the design system and the shared load are mocked, so the
 * returned element tree shows which body the row chose. No DOM, no renderer.
 */
interface Element {
    type: unknown;
    props: Record<string, unknown> & {children?: unknown};
}

const createElement = (type: unknown, props: Record<string, unknown> | null, ...children: unknown[]): Element =>
    ({type, props: {...props, children: children.length > 1 ? children : children[0]}});
const jsx = (type: unknown, props: Record<string, unknown>): Element => ({type, props});

vi.mock('react', () => {
    const react = {
        createElement,
        Fragment: 'Fragment',
        useMemo: (compute: () => unknown) => compute(),
        useState: (initial: unknown) => [typeof initial === 'function' ? (initial as () => unknown)() : initial, () => undefined]
    };
    return {...react, default: react};
});
vi.mock('react/jsx-runtime', () => ({jsx, jsxs: jsx, Fragment: 'Fragment'}));
vi.mock('react/jsx-dev-runtime', () => ({jsxDEV: jsx, Fragment: 'Fragment'}));
vi.mock('@jahia/moonstone', () => ({Dropdown: 'Dropdown', Input: 'Input', Loader: 'Loader', Typography: 'Typography'}));
vi.mock('react-i18next', () => ({useTranslation: () => ({t: (key: string) => key})}));
vi.mock('./refChoices', () => ({useRefChoices: () => ({status: 'idle', choices: []}), refChoiceOptions: () => []}));
vi.mock('./conditionalLogic.css', () => ({}));

const shared: {current: SharedSources} = {current: {sources: [], logicIdToSource: new Map(), installedModules: [], loading: false, errorKey: null}};
vi.mock('./sources', () => ({useSharedSources: () => shared.current}));

const props = {
    id: 'logics',
    value: '',
    onChange: () => undefined,
    field: {name: 'logics', readOnly: false},
    editorContext: {path: '/sites/s/home/notice', lang: 'en'}
} as unknown as SelectorProps;

const roles = (node: unknown): string[] => {
    if (Array.isArray(node)) return node.flatMap(roles);
    if (!node || typeof node !== 'object') return [];
    const {props: nodeProps} = node as Element;
    const role = nodeProps?.['data-sel-role'];
    const own = typeof role === 'string' ? [role] : [];
    return [...own, ...roles(nodeProps?.children)];
};

const texts = (node: unknown): string[] => {
    if (typeof node === 'string') return [node];
    if (Array.isArray(node)) return node.flatMap(texts);
    if (!node || typeof node !== 'object') return [];
    return texts((node as Element).props?.children);
};

describe('ConditionalLogicCmp', () => {
    beforeEach(() => {
        // The editor runs in jContent, whose page holds the UI language
        vi.stubGlobal('window', {contextJsParameters: {uilang: 'en'}});
        shared.current = {sources: [], logicIdToSource: new Map(), installedModules: [], loading: false, errorKey: null};
    });

    it('offers no rule outside a form, and says so', async () => {
        shared.current = {...shared.current, errorKey: 'conditionalLogic.outsideForm'};
        const {ConditionalLogicCmp} = await import('./ConditionalLogicCmp');

        const row = ConditionalLogicCmp(props);

        expect(roles(row)).toEqual(['logic-outside-form']);
        expect((row as unknown as Element).props.children).toBe('conditionalLogic.outsideForm');
    });

    it('keeps the source types after a failed load, which shows in the field rule only', async () => {
        shared.current = {...shared.current, errorKey: 'conditionalLogic.loadError'};
        const {ConditionalLogicCmp} = await import('./ConditionalLogicCmp');

        const row = ConditionalLogicCmp(props);

        expect(roles(row)).toContain('logic-rule');
        expect(texts(row)).toContain('conditionalLogic.loadError');
        expect(texts(row)).not.toContain('conditionalLogic.noSources');
    });
});
