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
        {item: 'item0', name: 'cv.pdf', mimeType: 'application/pdf', size: 10, bytesPresent: true,
            checks: [{name: 'remoteCheck', verdict: 'PASS', reasonCode: null}]},
        {item: 'item1', name: null, mimeType: null, size: null, bytesPresent: true,
            checks: [{name: 'remoteCheck', verdict: 'PASS', reasonCode: null}]}
    ],
    decision: null, audit: [], publicValues: null, sensitiveFields: [], allowedOperations: [], fileAccess: 'NONE',
    canAccessFiles: false
};

const render = (submission: HeldDetail, downloads?: {allowed: boolean; inert: boolean}) => renderToStaticMarkup(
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

/** The Download buttons of a markup: the item each one names, and its accessible name. */
const downloadsOf = (markup: string) => [...markup.matchAll(/<button[^>]*aria-label="([^"]*)"[^>]*data-sel-role="quarantine-download" data-item="([^"]*)"/g)]
    .map(match => ({label: match[1], item: match[2]}));

describe('SubmissionDetail', () => {
    it('names the table of the checks of each file by the name of the file, else by its item', () => {
        const markup = render(SUBMISSION);
        expect(markup).toContain('aria-label="quarantine.detail.checksTable {&quot;name&quot;:&quot;cv.pdf&quot;}"');
        expect(markup).toContain('aria-label="quarantine.detail.checksTable {&quot;name&quot;:&quot;item1&quot;}"');
    });

    it('shows no Download button unless the API allows it for the submission', () => {
        expect(downloadsOf(render(SUBMISSION, {allowed: true, inert: false}))).toEqual([]);
        expect(downloadsOf(render({...SUBMISSION, canAccessFiles: true}))).toEqual([]);
    });

    it('shows a Download button for each file with bytes, named by the visible word and the file', () => {
        const submission: HeldDetail = {...SUBMISSION, canAccessFiles: true,
            files: [SUBMISSION.files[0], {...SUBMISSION.files[1], bytesPresent: false}]};
        const markup = render(submission, {allowed: true, inert: false});

        expect(downloadsOf(markup)).toEqual([{item: 'item0', label: 'quarantine.download.label {&quot;name&quot;:&quot;cv.pdf&quot;}'}]);
        // the visible label is the start of the name (Label in Name), and the icon is hidden
        expect(markup).toMatch(/data-sel-role="quarantine-download"[^>]*>.*quarantine\.download\.button/s);
        expect(markup).toContain('quarantine.detail.bytesDeleted');
    });

    it('adds the position of a file to the name of its button when two files share a name', () => {
        const submission: HeldDetail = {...SUBMISSION, canAccessFiles: true,
            files: [SUBMISSION.files[0], {...SUBMISSION.files[1], name: 'cv.pdf'}]};

        expect(downloadsOf(render(submission, {allowed: true, inert: false})).map(one => one.label)).toEqual([
            'quarantine.download.labelPosition {&quot;name&quot;:&quot;cv.pdf&quot;,&quot;position&quot;:1,&quot;total&quot;:2}',
            'quarantine.download.labelPosition {&quot;name&quot;:&quot;cv.pdf&quot;,&quot;position&quot;:2,&quot;total&quot;:2}'
        ]);
    });

    it('removes the bidi controls that would hide the extension from the name of the button', () => {
        const submission: HeldDetail = {...SUBMISSION, canAccessFiles: true,
            files: [{...SUBMISSION.files[0], name: 'invoice\u202Efdp.exe'}]};
        const markup = render(submission, {allowed: true, inert: false});

        expect(downloadsOf(markup)[0].label).toContain('invoicefdp.exe');
        expect(markup).not.toContain('\u202E');
        // the visible name is isolated, and its heading takes the focus when the button is gone
        expect(markup).toMatch(/<h4[^>]*tabindex="-1"[^>]*data-sel-role="quarantine-file-title" data-item="item0"[^>]*><bdi>invoicefdp\.exe<\/bdi><\/h4>/);
    });

    it('says in plain text, not in an alert, why a submission in review offers no download', () => {
        const off = render(SUBMISSION, {allowed: true, inert: false});
        expect(off).toMatch(/<[^>]*data-sel-role="quarantine-download-off"[^>]*>quarantine\.download\.off</);
        expect(off).not.toMatch(/role="alert"[^>]*data-sel-role="quarantine-download-off"/);

        const noRole = render({...SUBMISSION, fileAccess: 'DOWNLOAD'}, {allowed: true, inert: false});
        expect(noRole).toContain('quarantine.download.noRole');
        expect(noRole).not.toContain('quarantine.download.off');
        // a stable reason for a test that reads no localized text
        expect(off).toContain('data-reason="off"');
        expect(noRole).toContain('data-reason="noRole"');
    });

    it('says nothing when the buttons show, the submission does not wait for a review, or no file has bytes', () => {
        const note = 'quarantine-download-off';
        expect(render({...SUBMISSION, fileAccess: 'DOWNLOAD', canAccessFiles: true}, {allowed: true, inert: false})).not.toContain(note);
        expect(render({...SUBMISSION, state: 'COMPLETED'}, {allowed: true, inert: false})).not.toContain(note);
        expect(render({...SUBMISSION, files: SUBMISSION.files.map(file => ({...file, bytesPresent: false}))},
            {allowed: true, inert: false})).not.toContain(note);
        expect(render(SUBMISSION)).not.toContain(note);
    });

    it('makes every Download button inert while an operation or a download runs', () => {
        const submission: HeldDetail = {...SUBMISSION, canAccessFiles: true};

        expect(render(submission, {allowed: true, inert: true})).toMatch(/aria-disabled="true"[^>]*data-sel-role="quarantine-download"/);
        expect(render(submission, {allowed: true, inert: false})).toMatch(/aria-disabled="false"[^>]*data-sel-role="quarantine-download"/);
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
