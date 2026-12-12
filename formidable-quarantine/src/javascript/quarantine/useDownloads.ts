import {useCallback, useEffect, useRef, useState} from 'react';
import type {Announce} from './components/Announcer';
import {downloadHeldFile, type DownloadResult, isolated} from './download';
import {uiContext} from './quarantine.utils';

type Translate = (key: string, options?: Record<string, unknown>) => string;

/** The file whose warning is open. */
export interface DownloadTarget {
    item: string;
    /** The name of the file with no control or bidi character, as the screen says it and saves it. */
    name: string;
}

export interface Downloads {
    /** The file whose warning is open, or null: a state of its own, so a refetch never unmounts the warning. */
    target: DownloadTarget | null;
    busy: boolean;
    /** The message of a refusal or a failure, which keeps the warning open; null when there is none. */
    failure: string | null;
    /** A refusal that no retry mends: only Cancel remains. */
    blocked: boolean;
    /** What the status region of the warning says while the request runs. */
    progress: string;
    /** Opens the warning of a file. */
    start: (item: string, name: string) => void;
    /** Downloads the file of the open warning. */
    confirm: () => void;
    /** Closes the warning, and aborts a request that runs. */
    cancel: () => void;
}

interface DownloadOptions {
    siteKey: string | undefined;
    /** The open submission, whose file the warning names. */
    openId: string | null;
    announce: Announce;
    /** Moves the focus to the Download button of the file, or where it falls back. */
    focusFile: (item: string) => void;
    /** Reads the detail again: the audit gained a record, or a refusal changed what the screen knows. */
    refetchDetail: () => Promise<unknown>;
    t: Translate;
}

/** The message of each refusal and failure, and whether it blocks a retry. */
const MESSAGES: Readonly<Record<Exclude<DownloadResult['kind'], 'saved' | 'aborted'>, {key: string; blocks: boolean}>> = {
    integrity: {key: 'quarantine.download.integrity', blocks: true},
    notAllowed: {key: 'quarantine.download.notAllowed', blocks: true},
    refused: {key: 'quarantine.download.refused', blocks: true},
    failed: {key: 'quarantine.download.failed', blocks: false}
};

// The success is announced once the warning is unmounted: the Modal would hide the status region of the screen.
export function useDownloads({siteKey, openId, announce, focusFile, refetchDetail, t}: DownloadOptions): Downloads {
    const [target, setTarget] = useState<DownloadTarget | null>(null);
    const [busy, setBusy] = useState(false);
    const [failure, setFailure] = useState<string | null>(null);
    const [blocked, setBlocked] = useState(false);
    const [progress, setProgress] = useState('');
    // the announcement of a download that ended, kept until the render that unmounts the warning has committed
    const doneRef = useRef<string | null>(null);
    const abortRef = useRef<AbortController | null>(null);

    useEffect(() => {
        const done = doneRef.current;
        if (!target && done) {
            doneRef.current = null;
            announce(done);
        }
    }, [target, announce]);

    // a request still running when the screen goes away saves nothing
    useEffect(() => () => abortRef.current?.abort(), []);

    const refetch = useCallback(() => {
        refetchDetail().catch(() => {
            // the detail shows its own failure; the download itself is over
        });
    }, [refetchDetail]);

    const start = useCallback((item: string, name: string) => {
        setTarget({item, name});
        setFailure(null);
        setBlocked(false);
        setProgress('');
    }, []);

    const cancel = useCallback(() => {
        abortRef.current?.abort();
        abortRef.current = null;
        const item = target?.item;
        setTarget(null);
        setBusy(false);
        setProgress('');
        setFailure(null);
        if (item) {
            focusFile(item);
        }
    }, [target, focusFile]);

    const confirm = useCallback(async () => {
        if (!target || !siteKey || !openId || busy) {
            return;
        }

        const controller = new AbortController();
        abortRef.current = controller;
        setBusy(true);
        // cleared first, so that the same message twice is read twice
        setFailure(null);
        setBlocked(false);
        setProgress(t('quarantine.download.running', {name: isolated(target.name)}));
        const result = await downloadHeldFile({
            siteKey,
            id: openId,
            item: target.item,
            fileName: target.name,
            contextPath: uiContext().contextPath,
            signal: controller.signal
        });
        if (abortRef.current !== controller || result.kind === 'aborted') {
            // Cancel closed the warning meanwhile, and placed the focus
            return;
        }

        abortRef.current = null;
        setBusy(false);
        setProgress('');
        if (result.kind === 'saved') {
            // set before the warning closes: the effect of that render announces it
            doneRef.current = t('quarantine.download.started', {name: isolated(target.name)});
            setTarget(null);
            focusFile(target.item);
            refetch();
            return;
        }

        const message = MESSAGES[result.kind];
        setBlocked(message.blocks);
        setFailure(t(message.key));
        // the audit may hold the refusal, and the submission may have left the review
        refetch();
    }, [target, siteKey, openId, busy, t, focusFile, refetch]);

    return {
        target,
        busy,
        failure,
        blocked,
        progress,
        start,
        confirm: () => {
            confirm();
        },
        cancel
    };
}
