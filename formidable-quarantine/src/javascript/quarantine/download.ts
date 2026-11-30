/**
 * The download of a held file: a POST of the screen, read as a blob and saved, never a link that opens the file
 * inline. The server checks the permissions, the file access, the state and the SHA-256, and records the download.
 */

/** The header that the servlet requires: a page of another origin cannot add it without a preflight. */
export const DOWNLOAD_HEADER = 'X-Requested-With';
export const DOWNLOAD_HEADER_VALUE = 'formidable-quarantine';

/** How long the object URL of a saved file stays valid: a revoke at once cancels the save in Firefox and Safari. */
export const REVOKE_DELAY = 1000;

/** The answer of a download, as the screen tells it. */
export type DownloadResult =
    | {kind: 'saved'}
    | {kind: 'aborted'}
    /** The bytes changed since intake: a retry cannot mend it. */
    | {kind: 'integrity'}
    /** The permissions, the file access or the state do not allow it: a retry cannot mend it. */
    | {kind: 'notAllowed'}
    /** Anything else, a submission in use included: a retry may work. */
    | {kind: 'failed'};

/** The codes of a refusal that no retry mends, with the result that tells it. */
const REFUSALS: Readonly<Record<string, DownloadResult>> = {
    INTEGRITY_FAILED: {kind: 'integrity'},
    NOT_FOUND: {kind: 'notAllowed'},
    NOT_ALLOWED: {kind: 'notAllowed'},
    NOT_IN_REVIEW: {kind: 'notAllowed'}
};

/** The URL of the servlet, under the context path of Jahia. */
export function downloadUrl(contextPath = ''): string {
    return `${contextPath}/modules/formidable-quarantine/download`;
}

/** The control and bidi characters that a name from a submitter must not bring into a label or a message. */
// eslint-disable-next-line no-control-regex -- the control characters are what the expression removes
const UNSAFE = /[\u0000-\u001F\u007F-\u009F\u061C\u200E\u200F\u202A-\u202E\u2066-\u2069]/g;

/** The name of a file as the screen shows it, and as the saved file takes it: no control or bidi character. */
export function safeName(name: string | null | undefined, fallback: string): string {
    const clean = (name ?? '').replaceAll(UNSAFE, '').trim();
    return clean || fallback;
}

/** Reads the code of a refusal, or nothing when the answer is not the JSON of a refusal. */
async function codeOf(response: Response): Promise<string | null> {
    try {
        const body: unknown = await response.json();
        const code = (body as {code?: unknown} | null)?.code;
        return typeof code === 'string' ? code : null;
    } catch {
        return null;
    }
}

interface DownloadRequest {
    siteKey: string;
    id: string;
    item: string;
    fileName: string;
    contextPath?: string;
    signal?: AbortSignal;
}

/** Fetches the file as a blob, then saves it; a refusal or a failure saves nothing. */
export async function downloadHeldFile(request: DownloadRequest): Promise<DownloadResult> {
    let response: Response;
    try {
        response = await fetch(downloadUrl(request.contextPath), {
            method: 'POST',
            credentials: 'same-origin',
            headers: {'Content-Type': 'application/json', [DOWNLOAD_HEADER]: DOWNLOAD_HEADER_VALUE},
            body: JSON.stringify({site: request.siteKey, id: request.id, item: request.item}),
            signal: request.signal
        });
    } catch {
        return request.signal?.aborted ? {kind: 'aborted'} : {kind: 'failed'};
    }

    if (!response.ok) {
        const code = await codeOf(response);
        return (code && REFUSALS[code]) || {kind: 'failed'};
    }

    let blob: Blob;
    try {
        blob = await response.blob();
    } catch {
        return request.signal?.aborted ? {kind: 'aborted'} : {kind: 'failed'};
    }

    if (request.signal?.aborted) {
        return {kind: 'aborted'};
    }

    saveBlob(blob, request.fileName);
    return {kind: 'saved'};
}

/**
 * Saves a blob through a temporary link that the screen never shows: hidden, out of the tab order, appended to the
 * body, outside the screen and any dialog, clicked with no focus, removed at once. The object URL is revoked later.
 */
export function saveBlob(blob: Blob, fileName: string): void {
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = fileName;
    link.rel = 'noopener';
    link.hidden = true;
    link.tabIndex = -1;
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), REVOKE_DELAY);
}
