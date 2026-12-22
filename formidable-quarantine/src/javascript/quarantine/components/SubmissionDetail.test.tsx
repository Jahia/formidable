// @vitest-environment jsdom
import React from 'react';
import {renderToStaticMarkup} from 'react-dom/server';
import {describe, expect, it, vi} from 'vitest';
import type {HeldDetail} from '../graphql';
import {SubmissionDetail} from './SubmissionDetail';

// a t that shows the options it gets, so a test reads what a label is built from
vi.mock('react-i18next', () => ({
    useTranslation: () => ({t: (key: string, options?: Record<string, unknown>) => (options ? `${key} ${JSON.stringify(options)}` : key)})
}));

const SUBMISSION: HeldDetail = {
    id: 'f/2026/11/26/held-1', formId: 'f', formTitle: 'Contact', createdAt: '2026-11-26T10:00:00Z', state: 'NEEDS_REVIEW',
    attempts: 1, reason: null,
    files: [
        {item: 'item0', name: 'cv.pdf', mimeType: 'application/pdf', size: 10, bytesPresent: true, checksListed: true,
            checks: [{name: 'remoteCheck', status: 'RECORDED', type: 'fmdbqnt:check', verdict: 'PASS', reasonCode: null, detail: null}]},
        {item: 'item1', name: null, mimeType: null, size: null, bytesPresent: true, checksListed: true,
            checks: [{name: 'remoteCheck', status: 'RECORDED', type: 'fmdbqnt:check', verdict: 'PASS', reasonCode: null, detail: null}]}
    ],
    decision: null, audit: [], publicValues: null, sensitiveFields: [], allowedOperations: [], fileAccess: 'NONE',
    canAccessFiles: false
};

const render = (submission: HeldDetail, downloads?: {inert: boolean}) => renderToStaticMarkup(
    <SubmissionDetail
        submission={submission}
        language="en"
        actions={null}
        changed={false}
        reloading={false}
        downloads={downloads ? {...downloads, onDownload: vi.fn()} : undefined}
        onReload={vi.fn()}
    />
);

/** The markup as a DOM, so that a test reads elements and attributes, never the markup through a pattern. */
const domOf = (markup: string): HTMLElement => {
    const host = document.createElement('div');
    host.innerHTML = markup;
    return host;
};

const DOWNLOAD = '[data-sel-role="quarantine-download"]';
const NOTE = '[data-sel-role="quarantine-download-off"]';

/** The Download buttons of a markup: the item each one names, and its accessible name. */
const downloadsOf = (markup: string) => Array.from(domOf(markup).querySelectorAll<HTMLElement>(DOWNLOAD))
    .map(button => ({label: button.getAttribute('aria-label'), item: button.dataset.item}));

describe('SubmissionDetail', () => {
    it('names the table of the checks of each file by the name of the file, else by its item', () => {
        const markup = render(SUBMISSION);
        expect(markup).toContain('aria-label="quarantine.detail.checksTable {&quot;name&quot;:&quot;cv.pdf&quot;}"');
        expect(markup).toContain('aria-label="quarantine.detail.checksTable {&quot;name&quot;:&quot;item1&quot;}"');
    });

    it('lists every check of the list, and says why a check has no verdict instead of showing one', () => {
        const submission: HeldDetail = {...SUBMISSION, files: [{...SUBMISSION.files[0], checks: [
            {name: 'virusScan', status: 'NOT_APPLICABLE', type: 'fmdbqnt:check', verdict: null, reasonCode: null, detail: null},
            {name: 'allowedFiles', status: 'RECORDED', type: 'fmdbqnt:check', verdict: 'FAIL', reasonCode: 'allowList.extensionRefused', detail: null},
            {name: 'sandbox', status: 'AFTER_STOP', type: 'fmdbqnt:check', verdict: null, reasonCode: null, detail: null}
        ]}]};
        const dom = domOf(render(submission));

        expect(Array.from(dom.querySelectorAll<HTMLElement>('[data-sel-role="quarantine-check-status"]'))
            .map(status => [status.dataset.status, status.textContent])).toEqual([
            ['NOT_APPLICABLE', 'quarantine.checkStatus.NOT_APPLICABLE'],
            ['AFTER_STOP', 'quarantine.checkStatus.AFTER_STOP']
        ]);
        expect(Array.from(dom.querySelectorAll<HTMLElement>('[data-sel-role="quarantine-verdict"]'))
            .map(verdict => verdict.dataset.verdict)).toEqual(['FAIL']);
    });

    it('shows the detail a check gave as plain text, under its reason code, and nothing for a check with none', () => {
        const DETAIL = '[data-sel-role="quarantine-check-detail"]';
        const detail = '<img src=x onerror="alert(1)"> **malware** family X';
        const submission: HeldDetail = {...SUBMISSION, files: [{...SUBMISSION.files[0], checks: [
            {name: 'remoteCheck', status: 'RECORDED', type: 'fmdbqnt:check', verdict: 'FAIL', reasonCode: 'scan.malware', detail},
            {name: 'allowedFiles', status: 'RECORDED', type: 'fmdbqnt:check', verdict: 'PASS', reasonCode: null, detail: 'no threat'},
            {name: 'sandbox', status: 'RECORDED', type: 'fmdbqnt:check', verdict: 'PASS', reasonCode: 'scan.clean', detail: null}
        ]}]};
        const dom = domOf(render(submission));

        const shown = Array.from(dom.querySelectorAll<HTMLElement>(DETAIL));
        expect(shown.map(one => one.textContent)).toEqual([
            `quarantine.detail.checkDetail ${detail}`, 'quarantine.detail.checkDetail no threat'
        ]);
        // the text stays text: no element comes out of it, and it is isolated from the label
        expect(dom.querySelector('img')).toBeNull();
        expect(dom.querySelector('strong')).toBeNull();
        expect(shown[0].querySelector('bdi')?.textContent).toBe(detail);
        // under the code of its reason, in the same cell
        expect(shown[0].closest('td')?.querySelector('code')?.textContent).toBe('scan.malware');
        expect(dom.querySelectorAll('td code').length).toBe(2);
    });

    it('says when the list of checks could not be read, so that the recorded outcomes are not taken for the list', () => {
        const NOT_LISTED = '[data-sel-role="quarantine-checks-not-listed"]';
        expect(domOf(render(SUBMISSION)).querySelector(NOT_LISTED)).toBeNull();
        const dom = domOf(render({...SUBMISSION, files: [{...SUBMISSION.files[0], checksListed: false}]}));
        expect(dom.querySelector(NOT_LISTED)?.textContent).toBe('quarantine.detail.checksNotListed');
    });

    it('marks a recorded check that the form no longer lists, but not when the whole list is not available', () => {
        const UNLISTED = '[data-sel-role="quarantine-check-unlisted"]';
        const removed = {name: 'oldScan', status: 'RECORDED', type: null, verdict: 'PASS', reasonCode: null, detail: null};
        const listed = {...SUBMISSION, files: [{...SUBMISSION.files[0], checks: [...SUBMISSION.files[0].checks, removed]}]};
        expect(Array.from(domOf(render(listed)).querySelectorAll(UNLISTED)).map(note => note.textContent))
            .toEqual(['quarantine.detail.checkUnlisted']);
        const notListed = {...listed, files: [{...listed.files[0], checksListed: false}]};
        expect(domOf(render(notListed)).querySelector(UNLISTED)).toBeNull();
    });

    it('says that the form lists no check, apart from a list that is not available', () => {
        const NO_CHECKS = '[data-sel-role="quarantine-no-checks"]';
        const empty = {...SUBMISSION, files: [{...SUBMISSION.files[0], checks: []}]};
        expect(domOf(render(empty)).querySelector(NO_CHECKS)?.textContent).toBe('quarantine.detail.noChecksListed');
        const notListed = {...empty, files: [{...empty.files[0], checksListed: false}]};
        expect(domOf(render(notListed)).querySelector(NO_CHECKS)?.textContent).toBe('quarantine.detail.noChecks');
    });

    it('shows no Download button unless the API allows it for the submission', () => {
        expect(downloadsOf(render(SUBMISSION, {inert: false}))).toEqual([]);
        expect(downloadsOf(render({...SUBMISSION, canAccessFiles: true}))).toEqual([]);
    });

    it('shows a Download button for each file with bytes, named by the visible word and the file', () => {
        const submission: HeldDetail = {...SUBMISSION, canAccessFiles: true,
            files: [SUBMISSION.files[0], {...SUBMISSION.files[1], bytesPresent: false}]};
        const markup = render(submission, {inert: false});

        expect(downloadsOf(markup)).toEqual([{item: 'item0', label: 'quarantine.download.label {"name":"cv.pdf"}'}]);
        // the visible label is the start of the name (Label in Name)
        expect(domOf(markup).querySelector(DOWNLOAD)?.textContent).toContain('quarantine.download.button');
        expect(markup).toContain('quarantine.detail.bytesDeleted');
    });

    it('adds the position of a file to the name of its button when two files share a name', () => {
        const submission: HeldDetail = {...SUBMISSION, canAccessFiles: true,
            files: [SUBMISSION.files[0], {...SUBMISSION.files[1], name: 'cv.pdf'}]};

        expect(downloadsOf(render(submission, {inert: false})).map(one => one.label)).toEqual([
            'quarantine.download.labelPosition {"name":"cv.pdf","position":1,"total":2}',
            'quarantine.download.labelPosition {"name":"cv.pdf","position":2,"total":2}'
        ]);
    });

    it('removes the bidi controls that would hide the extension from the name of the button', () => {
        const submission: HeldDetail = {...SUBMISSION, canAccessFiles: true,
            files: [{...SUBMISSION.files[0], name: 'invoice\u202Efdp.exe'}]};
        const markup = render(submission, {inert: false});

        expect(downloadsOf(markup)[0].label).toContain('invoicefdp.exe');
        expect(markup).not.toContain('\u202E');
        // the visible name is isolated, and its heading takes the focus when the button is gone
        const title = domOf(markup).querySelector<HTMLElement>('h4[data-sel-role="quarantine-file-title"]');
        expect(title?.dataset.item).toBe('item0');
        expect(title?.getAttribute('tabindex')).toBe('-1');
        expect(title?.querySelector('bdi')?.textContent).toBe('invoicefdp.exe');
    });

    it('says in plain text, not in an alert, why a submission in review offers no download', () => {
        const off = domOf(render(SUBMISSION, {inert: false})).querySelector<HTMLElement>(NOTE);
        expect(off?.textContent).toBe('quarantine.download.off');
        expect(off?.closest('[role="alert"]')).toBeNull();
        expect(off?.closest('[aria-live]')).toBeNull();

        const noRole = domOf(render({...SUBMISSION, fileAccess: 'DOWNLOAD'}, {inert: false})).querySelector<HTMLElement>(NOTE);
        expect(noRole?.textContent).toBe('quarantine.download.noRole');
        // a stable reason for a test that reads no localized text
        expect(off?.dataset.reason).toBe('off');
        expect(noRole?.dataset.reason).toBe('noRole');
    });

    it('says nothing when the buttons show, the submission does not wait for a review, or no file has bytes', () => {
        const note = 'quarantine-download-off';
        expect(render({...SUBMISSION, fileAccess: 'DOWNLOAD', canAccessFiles: true}, {inert: false})).not.toContain(note);
        expect(render({...SUBMISSION, state: 'COMPLETED'}, {inert: false})).not.toContain(note);
        expect(render({...SUBMISSION, files: SUBMISSION.files.map(file => ({...file, bytesPresent: false}))},
            {inert: false})).not.toContain(note);
        expect(render(SUBMISSION)).not.toContain(note);
    });

    it('makes every Download button inert while an operation or a download runs', () => {
        const submission: HeldDetail = {...SUBMISSION, canAccessFiles: true};
        const inertOf = (inert: boolean) => domOf(render(submission, {inert})).querySelector(DOWNLOAD)?.getAttribute('aria-disabled');

        expect(inertOf(true)).toBe('true');
        expect(inertOf(false)).toBe('false');
    });

    it('names the file of a download in the audit, and says when it was refused', () => {
        const submission: HeldDetail = {...SUBMISSION, audit: [
            {operation: 'download', user: 'quarReviewer', from: 'needsReview', to: 'needsReview', at: '2026-11-30T10:00:00Z', item: 'item0', reason: null},
            {operation: 'download', user: 'quarReviewer', from: 'needsReview', to: 'needsReview', at: '2026-11-30T10:01:00Z', item: 'item0', reason: 'INTEGRITY_FAILED'}
        ]};
        const markup = render(submission);

        // the name sits between U+2068 and U+2069, so a right-to-left name cannot reorder the sentence around it
        expect(markup).toContain('quarantine.audit.download {&quot;file&quot;:&quot;\u2068cv.pdf\u2069&quot;}');
        expect(markup).toContain('quarantine.audit.downloadRefused {&quot;file&quot;:&quot;\u2068cv.pdf\u2069&quot;}');
    });
});
