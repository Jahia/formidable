import {useCallback, useSyncExternalStore} from 'react';
import {registry} from '@jahia/ui-extender';
import {FORMIDABLE_MODE} from './paths';

/**
 * The parts of jContent's redux store this module reads: the site and the path of the accordion. jContent
 * exposes the store as window.jahia.reduxStore and keeps its state in the URL, so a navigation is a dispatch
 * of jContent's own jcontentGoto action, which builds the URL.
 */
interface JContentState {
    site?: string;
    jcontent?: {path?: string; mode?: string};
}

type JContentGoto = (data: {mode: string; path: string; params: Record<string, unknown>}, options: {replace: boolean}) => unknown;

interface JContentStore {
    getState(): JContentState;
    subscribe(listener: () => void): () => void;
    dispatch(action: unknown): unknown;
}

const store = (): JContentStore | undefined =>
    (globalThis as typeof globalThis & {jahia?: {reduxStore?: JContentStore}}).jahia?.reduxStore;

const NO_STORE = () => () => undefined;

/** One value of jContent's state, read again on every change of the store. A primitive, so React compares it. */
const useJContentValue = <T extends string | undefined>(select: (state: JContentState) => T): T => {
    const subscribe = useCallback((listener: () => void) => store()?.subscribe(listener) ?? NO_STORE(), []);
    return useSyncExternalStore(subscribe, () => select(store()?.getState() ?? {}));
};

export const useJContentSite = () => useJContentValue(state => state.site) ?? '';
export const useJContentPath = () => useJContentValue(state => state.jcontent?.path) ?? '';

/** Opens a path of the Formidable accordion, on the site and in the language jContent shows. */
export const goTo = (path: string, {replace = false} = {}) => {
    const {action} = registry.get('redux-action', 'jcontentGoto') as unknown as {action: JContentGoto};
    store()?.dispatch(action({mode: FORMIDABLE_MODE, path, params: {}}, {replace}));
};
