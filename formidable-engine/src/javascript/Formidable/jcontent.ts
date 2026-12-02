import {useCallback, useSyncExternalStore} from 'react';
import {formidableUrl} from './paths';

/**
 * The parts of jContent's redux store this module reads: the site, the language and the path of the
 * accordion. jContent exposes the store as window.jahia.reduxStore and keeps its state in the URL, so a
 * navigation is a push of the router, the action connected-react-router handles.
 */
interface JContentState {
    site?: string;
    language?: string;
    jcontent?: {path?: string; mode?: string};
}

interface JContentStore {
    getState(): JContentState;
    subscribe(listener: () => void): () => void;
    dispatch(action: unknown): unknown;
}

const store = (): JContentStore | undefined =>
    (globalThis as typeof globalThis & {jahia?: {reduxStore?: JContentStore}}).jahia?.reduxStore;

const NO_STORE = () => () => undefined;

/** One value of jContent's state, read again on every change of the store. A primitive, so React compares it. */
export const useJContentValue = <T extends string | undefined>(select: (state: JContentState) => T): T => {
    const subscribe = useCallback((listener: () => void) => store()?.subscribe(listener) ?? NO_STORE(), []);
    return useSyncExternalStore(subscribe, () => select(store()?.getState() ?? {}));
};

export const useJContentSite = () => useJContentValue(state => state.site) ?? '';
export const useJContentLanguage = () => useJContentValue(state => state.language) ?? 'en';
export const useJContentPath = () => useJContentValue(state => state.jcontent?.path) ?? '';

/** Opens a path of the Formidable accordion, on the site and in the language jContent shows. */
export const goTo = (path: string, {replace = false} = {}) => {
    const jcontent = store();
    if (!jcontent) {
        return;
    }

    const {site = '', language = 'en'} = jcontent.getState();
    jcontent.dispatch({
        type: '@@router/CALL_HISTORY_METHOD',
        payload: {method: replace ? 'replace' : 'push', args: [formidableUrl(site, language, path)]}
    });
};
