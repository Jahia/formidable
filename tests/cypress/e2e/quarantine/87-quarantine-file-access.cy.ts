import {createUser, deleteUser, enableModule, grantRoles, publishAndWaitJobEnding} from '@jahia/cypress';
import gql from 'graphql-tag';
import {QUARANTINE_DOWNLOAD_PATH} from '../../support/constants';
import {
	FORMIDABLE_TEST_SITE,
	QUARANTINE_FILE_ACCESS_ROLE,
	QUARANTINE_MANAGER_ROLE,
	QUARANTINE_MODULE_ID,
	createPublishedLiveFormPage,
	getRemoteStubCheckNode,
	getSaveToJcrActionNode
} from '../../support/fixtures';
import {SAME_ORIGIN, expectSuccessResponse, postDirectMultipartSubmission, withSameOriginHeaders} from '../security/support';
import {useFormidableSite} from '../support/useFormidableSite';
import {
	FILE_NAME,
	GraphqlAnswer,
	STUB_FILE,
	fields,
	heldIdOf,
	quarantineGraphql,
	readHeldSubmissions,
	runQuarantine,
	setQuarantineFileAccess,
	setUploadsRequireQuarantine,
	submissionWithText
} from './support';

const SITE = FORMIDABLE_TEST_SITE.key;
const SITE_PATH = `/sites/${SITE}`;
const QUARANTINE_PAGE = `/jahia/jcontent/${SITE}/en/apps/formidableQuarantine`;

// the manager holds the manager role alone, the reviewer both roles, the last user the file access role alone
const PASSWORD = 'quarFiles-Passw0rd!';
const MANAGER = 'quarFilesManager';
const REVIEWER = 'quarFilesReviewer';
const FILES_ONLY = 'quarFilesOnly';
const USERS = [MANAGER, REVIEWER, FILES_ONLY];

/** The header and the media type that the download requires, as the manager screen sends them. */
const DOWNLOAD_HEADERS = {
	Origin: SAME_ORIGIN,
	'Content-Type': 'application/json',
	'X-Requested-With': 'formidable-quarantine'
};

/** The text of the file of each submission: the run cannot decide, so the submission goes to review. */
const textOf = (claim: string): string => `${STUB_FILE.inconclusive}\nFile access claim ${claim}.`;

const asUser = (name: string): void => {
	cy.logout();
	cy.login(name, PASSWORD);
};

const asRoot = (): void => {
	cy.logout();
	cy.login();
};

/** Leaves jContent before root logs in again: a switch of user under an open Jahia UI can keep its cookie. */
const backToRoot = (): void => {
	cy.visit('/cms/logout', {failOnStatusCode: false});
	cy.login();
};

const submitAsGuest = (formId: string, text: string): void => {
	cy.logout();
	postDirectMultipartSubmission({formId, body: submissionWithText('Ada', text), headers: withSameOriginHeaders()})
		.then(expectSuccessResponse);
	cy.login();
};

/** The answer of the servlet to a download, as the user of the session. */
const download = (path: string, headers: Record<string, string> = DOWNLOAD_HEADERS, item = 'item0'):
	Cypress.Chainable<Cypress.Response<unknown>> =>
	cy.request({
		method: 'POST',
		url: QUARANTINE_DOWNLOAD_PATH,
		headers,
		body: JSON.stringify({site: SITE, id: heldIdOf(path), item}),
		failOnStatusCode: false
	});

/** The code of a refusal of the servlet: the JSON of its answer. */
const codeOf = (response: Cypress.Response<unknown>): string | undefined =>
	(typeof response.body === 'object' ? (response.body as {code?: string} | null)?.code : undefined);

interface FileAccessAnswer {
	formidableQuarantine: {
		fileAccess: 'NONE' | 'DOWNLOAD';
		canAccessFiles: boolean;
		submission: {
			state: string;
			fileAccess: 'NONE' | 'DOWNLOAD';
			canAccessFiles: boolean;
			audit: Array<{operation: string; user: string | null; from: string; to: string; item: string | null; reason: string | null}>;
		} | null;
	} | null;
}

/** The file access of the site and of one held submission, as the user of the session reads them. */
const readFileAccess = (path: string): Cypress.Chainable<FileAccessAnswer['formidableQuarantine']> =>
	quarantineGraphql<FileAccessAnswer>(
		`query($siteKey: String!, $id: String!) {
			formidableQuarantine(siteKey: $siteKey) {
				fileAccess canAccessFiles
				submission(id: $id) {state fileAccess canAccessFiles audit {operation user from to item reason}}
			}
		}`,
		{siteKey: SITE, id: heldIdOf(path)}
	).then(response => {
		expect((response.body as GraphqlAnswer<unknown>).errors ?? [], 'errors of the read of the file access').to.deep.equal([]);
		return response.body.data?.formidableQuarantine ?? null;
	});

/** Sets the file access of the site settings, in the default workspace where they are edited, or clears it. */
const setSiteFileAccess = (value: 'none' | 'download' | null): void => {
	cy.apollo({
		mutation: value === null
			? gql`mutation clearFileAccess($path: String!) {
				jcr {mutateNode(pathOrId: $path) {addMixins(mixins: ["fmdbqmix:quarantineSite"]) mutateProperty(name: "fileAccess") {delete}}}
			}`
			: gql`mutation setFileAccess($path: String!, $value: String!) {
				jcr {mutateNode(pathOrId: $path) {addMixins(mixins: ["fmdbqmix:quarantineSite"]) mutateProperty(name: "fileAccess") {setValue(value: $value)}}}
			}`,
		variables: value === null ? {path: SITE_PATH} : {path: SITE_PATH, value}
	});
};

// the configuration admin applies the edit after the provisioning call returns: wait until the API answers it
const setPlatformFileAccess = (value: 'none' | 'download', anyHeld: string): void => {
	setQuarantineFileAccess(value);
	const expected = value === 'download' ? 'DOWNLOAD' : 'NONE';
	cy.waitUntil(() => readFileAccess(anyHeld).then(read => read?.fileAccess === expected),
		{timeout: 30000, interval: 500, errorMsg: `The file access of the platform did not become ${value}`});
};

// tests/scenarios/quarantine.md, Q55 to Q62
describe('Quarantine - 87 The file access and the download of a held file', () => {
	useFormidableSite();

	/** Three submissions in review of a form with no policy, one of a form whose policy lowers, one whose policy says download. */
	let held: string[];
	let lowered: string;
	let raised: string;

	before(() => {
		cy.login();
		enableModule(QUARANTINE_MODULE_ID, SITE);
		setUploadsRequireQuarantine(false);
		USERS.forEach(name => createUser(name, PASSWORD));
		grantRoles(SITE_PATH, [QUARANTINE_MANAGER_ROLE], MANAGER, 'USER');
		grantRoles(SITE_PATH, [QUARANTINE_MANAGER_ROLE, QUARANTINE_FILE_ACCESS_ROLE], REVIEWER, 'USER');
		grantRoles(SITE_PATH, [QUARANTINE_FILE_ACCESS_ROLE], FILES_ONLY, 'USER');
		// the permissions are checked on the live site node: the grants apply once the site is published
		publishAndWaitJobEnding(SITE_PATH);
		setSiteFileAccess(null);

		createPublishedLiveFormPage('quarantine-files-form', 'Quarantine files form', fields(), undefined, undefined, {
			qualifiers: [getRemoteStubCheckNode()],
			deferredActions: [getSaveToJcrActionNode()]
		}).then(({formId}) => {
			['one', 'two', 'three'].forEach(claim => submitAsGuest(formId, textOf(claim)));
			runQuarantine(formId).its('processed').should('have.length', 3);
			readHeldSubmissions(formId).then(records => {
				expect(records.map(one => one.state), 'states').to.deep.equal(['needsReview', 'needsReview', 'needsReview']);
				held = records.map(one => one.path);
			});
		});
		createPublishedLiveFormPage('quarantine-files-lowered', 'Quarantine files lowered', fields(), undefined, undefined, {
			mixins: ['fmdbmix:quarantine', 'fmdbqmix:quarantinePolicy'],
			properties: [{name: 'fileAccess', value: 'none'}],
			qualifiers: [getRemoteStubCheckNode()],
			deferredActions: [getSaveToJcrActionNode()]
		}).then(({formId}) => {
			submitAsGuest(formId, textOf('lowered'));
			runQuarantine(formId).its('processed').should('have.length', 1);
			readHeldSubmissions(formId).then(([record]) => {
				expect(record.state, 'state of the lowered form').to.eq('needsReview');
				lowered = record.path;
			});
		});
		createPublishedLiveFormPage('quarantine-files-raised', 'Quarantine files raised', fields(), undefined, undefined, {
			mixins: ['fmdbmix:quarantine', 'fmdbqmix:quarantinePolicy'],
			properties: [{name: 'fileAccess', value: 'download'}],
			qualifiers: [getRemoteStubCheckNode()],
			deferredActions: [getSaveToJcrActionNode()]
		}).then(({formId}) => {
			submitAsGuest(formId, textOf('raised'));
			runQuarantine(formId).its('processed').should('have.length', 1);
			readHeldSubmissions(formId).then(([record]) => {
				expect(record.state, 'state of the raised form').to.eq('needsReview');
				raised = record.path;
			});
		});
	});

	after(() => {
		cy.logout();
		cy.login();
		setSiteFileAccess(null);
		if (held?.length) {
			setPlatformFileAccess('none', held[0]);
		} else {
			setQuarantineFileAccess('none');
		}
		USERS.forEach(name => deleteUser(name));
	});

	it('Q55: with the default file access, none, no download is offered or served, even to a holder of both roles', () => {
		setPlatformFileAccess('none', held[0]);
		asUser(REVIEWER);
		readFileAccess(held[0]).then(read => {
			expect(read?.fileAccess, 'file access of the site').to.eq('NONE');
			expect(read?.canAccessFiles, 'the site').to.eq(false);
			expect(read?.submission?.canAccessFiles, 'the submission').to.eq(false);
		});
		download(held[0]).then(response => {
			expect(response.status, 'status').to.eq(403);
			expect(codeOf(response), 'code').to.eq('NOT_ALLOWED');
			expect(JSON.stringify(response.body), 'no byte').to.not.contain('File access claim');
		});

		cy.visit(QUARANTINE_PAGE);
		cy.get('[data-sel-role="quarantine-app"]', {timeout: 60000}).should('exist');
		cy.get(`[data-sel-role="quarantine-open"][data-id="${heldIdOf(held[0])}"]`).click();
		cy.get('[data-sel-role="quarantine-file"]').should('exist');
		cy.get('[data-sel-role="quarantine-download"]').should('not.exist');
		// the detail says why, in plain text
		cy.get('[data-sel-role="quarantine-download-off"]').should('have.attr', 'data-reason', 'off')
			.and('not.have.attr', 'role');
		backToRoot();
		readFileAccess(held[0]).then(read => {
			expect(read?.submission?.audit.map(record => record.operation), 'audit').to.deep.equal(['run']);
		});
	});

	it('Q56: a manager without the file permission, and a holder of the file permission alone, get the answer of no file', () => {
		setPlatformFileAccess('download', held[0]);
		asUser(MANAGER);
		readFileAccess(held[0]).then(read => {
			expect(read?.fileAccess, 'file access of the site').to.eq('DOWNLOAD');
			expect(read?.submission?.canAccessFiles, 'a manager alone').to.eq(false);
		});
		download(held[0]).then(response => {
			expect(response.status, 'status for a manager alone').to.eq(404);
			expect(codeOf(response), 'code').to.eq('NOT_FOUND');
		});
		// the screen shows no Download button, and says that the role is missing
		cy.visit(QUARANTINE_PAGE);
		cy.get('[data-sel-role="quarantine-app"]', {timeout: 60000}).should('exist');
		cy.get(`[data-sel-role="quarantine-open"][data-id="${heldIdOf(held[0])}"]`).click();
		cy.get('[data-sel-role="quarantine-file"]').should('exist');
		cy.get('[data-sel-role="quarantine-download"]').should('not.exist');
		cy.get('[data-sel-role="quarantine-download-off"]').should('have.attr', 'data-reason', 'noRole');
		cy.visit('/cms/logout', {failOnStatusCode: false});
		asUser(FILES_ONLY);
		download(held[0]).then(response => {
			expect(response.status, 'status for the file permission alone').to.eq(404);
			expect(codeOf(response), 'code').to.eq('NOT_FOUND');
		});
		asRoot();
		readFileAccess(held[0]).then(read => {
			expect(read?.submission?.audit.map(record => record.operation), 'audit').to.deep.equal(['run']);
		});
	});

	it('Q57 and Q58: a reviewer downloads the file as an attachment, and the audit names the reviewer and the item', () => {
		setPlatformFileAccess('download', held[0]);
		asUser(REVIEWER);
		readFileAccess(held[0]).its('submission.canAccessFiles').should('eq', true);
		download(held[0]).then(response => {
			expect(response.status, 'status').to.eq(200);
			expect(response.body, 'the bytes of the intake').to.eq(textOf('one'));
			expect(response.headers['content-type'], 'type').to.match(/^application\/octet-stream/);
			expect(response.headers['content-disposition'], 'disposition').to.eq(
				`attachment; filename="${FILE_NAME}"; filename*=UTF-8''${FILE_NAME}`);
			expect(response.headers['x-content-type-options'], 'nosniff').to.eq('nosniff');
			expect(response.headers['cache-control'], 'cache').to.contain('no-store');
			expect(response.headers['content-security-policy'], 'policy').to.contain('sandbox');
		});
		asRoot();
		readFileAccess(held[0]).then(read => {
			expect(read?.submission?.state, 'a download moves no state').to.eq('NEEDS_REVIEW');
			const last = read?.submission?.audit.at(-1);
			expect([last?.operation, last?.user, last?.from, last?.to, last?.item, last?.reason], 'audit of the download')
				.to.deep.equal(['download', REVIEWER, 'needsReview', 'needsReview', 'item0', null]);
		});
	});

	it('Q59: bytes changed since intake are refused, the refusal is in the audit, and the submission stays in review', () => {
		setPlatformFileAccess('download', held[1]);
		cy.executeGroovy('groovy/replaceQuarantineItemBinary.groovy', {
			__PATH__: `${held[1]}/item0`,
			__TEXT__: 'Bytes written after intake.'
		});
		asUser(REVIEWER);
		download(held[1]).then(response => {
			expect(response.status, 'status').to.eq(422);
			expect(codeOf(response), 'code').to.eq('INTEGRITY_FAILED');
			expect(JSON.stringify(response.body), 'no byte').to.not.contain('Bytes written after intake');
		});
		asRoot();
		readFileAccess(held[1]).then(read => {
			expect(read?.submission?.state, 'state').to.eq('NEEDS_REVIEW');
			const last = read?.submission?.audit.at(-1);
			expect([last?.operation, last?.user, last?.item, last?.reason], 'audit of the refusal')
				.to.deep.equal(['download', REVIEWER, 'item0', 'INTEGRITY_FAILED']);
		});
	});

	it('Q60: a site or a form lowers the file access and never raises the platform value', () => {
		// the platform allows it: a form whose policy says none still refuses, and a site that says none refuses all
		setPlatformFileAccess('download', held[2]);
		asUser(REVIEWER);
		readFileAccess(lowered).then(read => {
			expect(read?.fileAccess, 'the site').to.eq('DOWNLOAD');
			expect(read?.submission?.fileAccess, 'the lowered form').to.eq('NONE');
			expect(read?.submission?.canAccessFiles, 'the lowered form').to.eq(false);
		});
		download(lowered).then(response => {
			expect(response.status, 'status of the lowered form').to.eq(403);
			expect(codeOf(response), 'code of the lowered form').to.eq('NOT_ALLOWED');
		});
		asRoot();
		setSiteFileAccess('none');
		asUser(REVIEWER);
		readFileAccess(held[2]).its('fileAccess').should('eq', 'NONE');
		download(held[2]).then(response => expect(codeOf(response), 'code under a site of none').to.eq('NOT_ALLOWED'));

		// the platform says none: a site and a form that say download change nothing
		asRoot();
		setSiteFileAccess('download');
		setQuarantineFileAccess('none');
		cy.waitUntil(() => readFileAccess(held[2]).then(read => read?.fileAccess === 'NONE'),
			{timeout: 30000, interval: 500, errorMsg: 'The file access of the platform did not become none'});
		asUser(REVIEWER);
		readFileAccess(held[2]).then(read => {
			expect(read?.fileAccess, 'a site of download under a platform of none').to.eq('NONE');
			expect(read?.submission?.canAccessFiles, 'the submission').to.eq(false);
		});
		download(held[2]).then(response => expect(codeOf(response), 'code').to.eq('NOT_ALLOWED'));
		readFileAccess(raised).then(read => {
			expect(read?.submission?.fileAccess, 'a form of download under a platform of none').to.eq('NONE');
			expect(read?.submission?.canAccessFiles, 'the raised form').to.eq(false);
		});
		download(raised).then(response => expect(codeOf(response), 'code of the raised form').to.eq('NOT_ALLOWED'));
		asRoot();
		setSiteFileAccess(null);
		[held[2], raised].forEach(path => readFileAccess(path).then(read => {
			expect(read?.submission?.audit.map(record => record.operation), 'audit').to.deep.equal(['run']);
		}));
	});

	it('Q61: a download in a shape that a cross-site page can forge is refused, and writes nothing', () => {
		setPlatformFileAccess('download', held[2]);
		asUser(REVIEWER);
		const refused = (status: number, code: string | undefined, what: string) => (response: Cypress.Response<unknown>) => {
			expect(response.status, `status of ${what}`).to.eq(status);
			expect(codeOf(response), `code of ${what}`).to.eq(code);
		};
		// no header of the screen: a form or a simple fetch of another site
		download(held[2], {Origin: SAME_ORIGIN, 'Content-Type': 'application/json'}).then(refused(403, 'FORBIDDEN', 'no header'));
		// a simple request with no preflight: text/plain, with the JSON inside
		download(held[2], {...DOWNLOAD_HEADERS, 'Content-Type': 'text/plain;application/json'})
			.then(refused(415, 'UNSUPPORTED_MEDIA_TYPE', 'text/plain'));
		cy.request({
			method: 'POST', url: QUARANTINE_DOWNLOAD_PATH, form: true, failOnStatusCode: false,
			body: {site: SITE, id: heldIdOf(held[2]), item: 'item0'}
		}).then(refused(403, 'FORBIDDEN', 'a form post'));
		// another origin with every header of the screen: the API filter alone refuses it
		download(held[2], {...DOWNLOAD_HEADERS, Origin: 'https://attacker.example'}).then(refused(403, 'FORBIDDEN', 'another origin'));
		// this origin, but the browser marks the request cross-site: jahia-csrf-guard refuses it before the servlet does
		download(held[2], {...DOWNLOAD_HEADERS, 'Sec-Fetch-Site': 'cross-site'}).then(refused(403, undefined, 'cross-site'));
		// a GET, which a link of another site sends with the cookie: the servlet has no GET
		cy.request({method: 'GET', url: QUARANTINE_DOWNLOAD_PATH, failOnStatusCode: false}).its('status').should('eq', 405);
		asRoot();
		readFileAccess(held[2]).then(read => {
			expect(read?.submission?.audit.map(record => record.operation), 'audit').to.deep.equal(['run']);
		});
		// the control: the same request as the screen sends it runs
		asUser(REVIEWER);
		download(held[2]).its('status').should('eq', 200);
		asRoot();
	});

	it('Q62: on the screen, a reviewer downloads a file after a warning, and the audit names the download', () => {
		setPlatformFileAccess('download', held[0]);
		asUser(REVIEWER);
		const downloadsOf = (read: FileAccessAnswer['formidableQuarantine']): number =>
			read?.submission?.audit.filter(record => record.operation === 'download' && record.user === REVIEWER && !record.reason).length ?? 0;
		readFileAccess(held[0]).then(downloadsOf).as('downloadsBefore');
		cy.intercept('POST', `**${QUARANTINE_DOWNLOAD_PATH}`).as('download');
		cy.visit(QUARANTINE_PAGE);
		cy.get('[data-sel-role="quarantine-app"]', {timeout: 60000}).should('exist');
		cy.get(`[data-sel-role="quarantine-open"][data-id="${heldIdOf(held[0])}"]`).click();
		cy.get('[data-sel-role="quarantine-download"][data-item="item0"]')
			.should('have.attr', 'aria-label').and('contain', FILE_NAME);
		cy.get('[data-sel-role="quarantine-download"][data-item="item0"]').click();

		cy.get('[data-sel-role="quarantine-confirm-download"]').should('have.attr', 'role', 'alertdialog');
		// Cancel takes the first focus: Enter never downloads by accident
		cy.focused().should('have.attr', 'data-sel-role', 'quarantine-confirm-cancel');
		cy.get('[data-sel-role="quarantine-confirm-ok"]').click();
		cy.wait('@download').then(interception => {
			expect(interception.request.headers['x-requested-with'], 'header of the screen').to.eq('formidable-quarantine');
			expect(interception.response?.statusCode, 'status').to.eq(200);
		});
		cy.get('[data-sel-role="quarantine-confirm-download"]').should('not.exist');
		cy.get('[data-sel-role="quarantine-status"]').should('contain.text', FILE_NAME);
		cy.focused().should('have.attr', 'data-sel-role', 'quarantine-download');
		cy.get('[data-sel-role="quarantine-audit"]').should('contain.text', FILE_NAME);
		// the audit held a download of Q57 already: the screen adds one record
		cy.get<number>('@downloadsBefore').then(before => {
			readFileAccess(held[0]).then(downloadsOf).should('eq', before + 1);
		});
		backToRoot();
	});
});

