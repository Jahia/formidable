// @vitest-environment jsdom
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {downloadHeldFile, downloadUrl, isolated, REVOKE_DELAY, safeName, saveBlob} from './download';

describe('downloadUrl', () => {
    it('puts the servlet under the context path of Jahia', () => {
        expect(downloadUrl()).toBe('/modules/formidable-quarantine/download');
        expect(downloadUrl('/dx')).toBe('/dx/modules/formidable-quarantine/download');
    });
});

describe('safeName', () => {
    it('removes the control and bidi characters of a name from a submitter', () => {
        expect(safeName('invoice\u202Efdp.exe', 'item0')).toBe('invoicefdp.exe');
        expect(safeName('a\u0000b\u2066c\u200F.pdf', 'item0')).toBe('abc.pdf');
    });

    it('falls back on the item when nothing is left', () => {
        expect(safeName(null, 'item1')).toBe('item1');
        expect(safeName('\u202E ', 'item1')).toBe('item1');
    });

    it('isolates a name inside a sentence, as a bdi does in markup', () => {
        expect(isolated('\u0645\u0644\u0641.pdf')).toBe('\u2068\u0645\u0644\u0641.pdf\u2069');
    });

    it('removes the path separators, as the name that the server sends does', () => {
        expect(safeName(String.raw`../..\etc/passwd`, 'item0')).toBe('....etcpasswd');
        expect(safeName('..', 'item2')).toBe('item2');
        expect(safeName(' ./', 'item2')).toBe('item2');
    });
});

describe('downloadHeldFile', () => {
    const request = {siteKey: 'digitall', id: 'f/2026/11/26/held-1', item: 'item0', fileName: 'cv.pdf'};
    const respond = (status: number, body: unknown) => vi.fn().mockResolvedValue({
        ok: status === 200, status, json: async () => body, blob: async () => new Blob(['x'])
    });

    beforeEach(() => {
        vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
        Object.defineProperty(URL, 'createObjectURL', {configurable: true, value: vi.fn(() => 'blob:held')});
        Object.defineProperty(URL, 'revokeObjectURL', {configurable: true, value: vi.fn()});
    });

    afterEach(() => {
        vi.unstubAllGlobals();
        vi.restoreAllMocks();
    });

    it('tells each refusal that no retry mends from a failure that a retry may', async () => {
        const cases: Array<[number, unknown, string]> = [
            [422, {code: 'INTEGRITY_FAILED'}, 'integrity'],
            [404, {code: 'NOT_FOUND'}, 'notAllowed'],
            [403, {code: 'NOT_ALLOWED'}, 'notAllowed'],
            [409, {code: 'NOT_IN_REVIEW'}, 'notAllowed'],
            [403, {code: 'FORBIDDEN'}, 'refused'],
            [415, {code: 'UNSUPPORTED_MEDIA_TYPE'}, 'refused'],
            [400, {code: 'BAD_REQUEST'}, 'refused'],
            [413, {code: 'BAD_REQUEST'}, 'refused'],
            [409, {code: 'CONFLICT'}, 'failed'],
            [500, {code: 'FAILED'}, 'failed'],
            [500, 'not json', 'failed'],
            // jahia-csrf-guard refuses a cross-site write before the servlet, with no code
            [403, 'not json', 'refused'],
            [403, {}, 'refused']
        ];
        for (const [status, body, kind] of cases) {
            vi.stubGlobal('fetch', respond(status, body));
            expect(await downloadHeldFile(request), `${status} ${JSON.stringify(body)}`).toEqual({kind});
        }
    });

    it('answers aborted when the request was aborted', async () => {
        const controller = new AbortController();
        controller.abort();
        vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new DOMException('aborted', 'AbortError')));

        expect(await downloadHeldFile({...request, signal: controller.signal})).toEqual({kind: 'aborted'});
    });
});

describe('saveBlob', () => {
    beforeEach(() => {
        vi.useFakeTimers();
        Object.defineProperty(URL, 'createObjectURL', {configurable: true, value: vi.fn(() => 'blob:held')});
        Object.defineProperty(URL, 'revokeObjectURL', {configurable: true, value: vi.fn()});
    });

    afterEach(() => {
        vi.useRealTimers();
        vi.restoreAllMocks();
    });

    it('clicks a hidden link out of the tab order, removes it, and revokes the URL later', () => {
        const clicked: HTMLAnchorElement[] = [];
        vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
            clicked.push(this);
        });

        saveBlob(new Blob(['x']), 'cv.pdf');

        expect(clicked).toHaveLength(1);
        expect(clicked[0].download).toBe('cv.pdf');
        expect(clicked[0].hidden).toBe(true);
        expect(clicked[0].tabIndex).toBe(-1);
        expect(clicked[0].isConnected).toBe(false);
        expect(URL.revokeObjectURL).not.toHaveBeenCalled();
        vi.advanceTimersByTime(REVOKE_DELAY);
        expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:held');
    });
});
