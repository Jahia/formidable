import {afterEach, describe, expect, it, vi} from 'vitest';

/**
 * useSharedSources with React mocked as one render cell: state persists between calls of the hook, an effect runs
 * once on the first call, and the GraphQL answer comes from a stubbed fetch.
 */
const cell: {state: unknown[]; effects: number; index: number} = {state: [], effects: 0, index: 0};

vi.mock('react', () => ({
    useMemo: (compute: () => unknown) => compute(),
    useState: (initial: unknown) => {
        const slot = cell.index++;
        if (!(slot in cell.state)) cell.state[slot] = initial;
        return [cell.state[slot], (next: unknown) => {
            cell.state[slot] = next;
        }];
    },
    useEffect: (effect: () => void) => {
        if (cell.effects++ === 0) effect();
    }
}));

const answering = (nodeByPath: unknown) => vi.fn().mockResolvedValue({ok: true, json: async () => ({data: {jcr: {nodeByPath}}})});
const node = {uuid: 'u', workspace: 'EDIT', name: 'notice', path: '/sites/s/home/notice', primaryNodeType: {name: 'acme:notice'}};

const render = async (fetchStub: ReturnType<typeof vi.fn>) => {
    vi.stubGlobal('fetch', fetchStub);
    const {useSharedSources, forgetSources} = await import('./sources');
    forgetSources();
    const call = () => {
        cell.index = 0;
        return useSharedSources('/sites/s/home/notice', {workspace: 'EDIT', language: 'en', defaultLanguage: 'en'});
    };
    expect(call().loading).toBe(true);
    await vi.waitFor(() => expect(call().loading).toBe(false));
    return call();
};

describe('useSharedSources', () => {
    afterEach(() => {
        cell.state = [];
        cell.effects = 0;
        vi.unstubAllGlobals();
        vi.restoreAllMocks();
    });

    it('says a node with no form root above it is outside a form, and logs nothing', async () => {
        const log = vi.spyOn(console, 'error').mockImplementation(() => undefined);

        const view = await render(answering({...node, ancestors: [], formRootFlags: [{isFormRoot: false}]}));

        expect(view.errorKey).toBe('conditionalLogic.outsideForm');
        expect(log).not.toHaveBeenCalled();
    });

    it('logs any other failure, and reports it as a failed load', async () => {
        const log = vi.spyOn(console, 'error').mockImplementation(() => undefined);

        const view = await render(answering({...node, ancestors: [], formRootFlags: [{isFormRoot: true}]}));

        expect(view.errorKey).toBe('conditionalLogic.loadError');
        expect(log).toHaveBeenCalledOnce();
    });
});
