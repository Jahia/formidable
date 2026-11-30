import {enableModule} from '@jahia/cypress';
import gql from 'graphql-tag';
import {
	FORMIDABLE_TEST_SITE,
	QUARANTINE_MODULE_ID,
	createPublishedLiveFormPage,
	getAllowListCheckNode,
	getSaveToJcrActionNode
} from '../../support/fixtures';
import {expectSuccessResponse, postDirectMultipartSubmission, withSameOriginHeaders} from '../security/support';
import {useFormidableSite} from '../support/useFormidableSite';
import {
	FILE_NAME,
	FILE_TEXT,
	fields,
	quarantineGraphql,
	runQuarantine,
	setUploadsRequireQuarantine,
	submissionWithText
} from './support';

/** How long a mail may take from the run to the mailbox: the mail service queues it. */
const MAIL_DELAY = {timeout: 30000, interval: 500};

/** The route of the manager screen of the test site, after the server and the context path. */
const MANAGER_SCREEN = `/jahia/jcontent/${FORMIDABLE_TEST_SITE.key}/en/apps/formidableQuarantine`;

/** The context path of Jahia, from the base URL of the run: empty at the root, such as /dx otherwise. */
const contextPath = (): string => new URL(Cypress.config('baseUrl') ?? 'http://localhost').pathname.replace(/\/$/, '');

const escapeRegExp = (text: string): string => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

const SITE_PATH = `/sites/${FORMIDABLE_TEST_SITE.key}`;

const SET_ADDRESSES = `mutation setDigestAddresses($path: String!, $addresses: [String]) {
	jcr {mutateNode(pathOrId: $path) {addMixins(mixins: ["fmdbqmix:quarantineSite"]) mutateProperty(name: "digestAddresses") {setValues(values: $addresses)}}}
}`;

const READ_ADDRESSES = `query digestAddresses($path: String!) {
	jcr {nodeByPath(path: $path) {property(name: "digestAddresses") {values}}}
}`;

interface AddressesAnswer {
	jcr?: {nodeByPath?: {property?: {values?: string[]} | null}};
}

/** An address that no earlier attempt wrote to: the mailbox keeps the mails of an earlier run, and of a retry. */
const recipient = (name: string): string => `${name}-${Date.now()}@formidable.test`;

/** A form title no earlier attempt used, so that a search of the mailbox finds the mails of this attempt alone. */
const uniqueTitle = (name: string): string => `${name} ${Date.now()}`;

interface DigestMail {
	subject: string;
	text: string;
	html: string;
}

/** Sets the addresses of the review digest in the settings of the test site, or removes them all. */
const setDigestAddresses = (addresses: string[]): void => {
	if (addresses.length === 0) {
		cy.apollo({
			mutation: gql`
				mutation clearDigestAddresses($path: String!) {
					jcr {mutateNode(pathOrId: $path) {addMixins(mixins: ["fmdbqmix:quarantineSite"]) mutateProperty(name: "digestAddresses") {delete}}}
				}
			`,
			variables: {path: SITE_PATH}
		});
		return;
	}
	cy.apollo({mutation: gql(SET_ADDRESSES), variables: {path: SITE_PATH, addresses}});
};

/** The one digest sent to the address. */
const digestSentTo = (address: string): Cypress.Chainable<DigestMail> => {
	const query = `to:${address}`;
	cy.mailpitHasEmailsBySearch(query, 0, 1, MAIL_DELAY);
	return cy.mailpitSearchEmails(query).then(found => {
		expect(found.messages, `mails sent to ${address}`).to.have.length(1);
		return cy.mailpitGetMail(found.messages[0].ID);
	}).then(mail => ({subject: mail.Subject, text: mail.Text, html: mail.HTML}));
};

/** Submits a text file to the form as a guest, with a value no digest may show, and expects it accepted. */
const submitAsGuest = (formId: string, value: string): void => {
	cy.logout();
	postDirectMultipartSubmission({formId, body: submissionWithText(value, FILE_TEXT), headers: withSameOriginHeaders()})
		.then(response => {
			expectSuccessResponse(response);
			cy.login();
		});
};

/**
 * Holds a submission on a form of that title, and runs the checks of the form once into the state. A form with no
 * check sends its submission to review; a form whose allow-list passes the file releases it.
 */
const holdAndRun = (formName: string, title: string, review: boolean, value: string): void => {
	createPublishedLiveFormPage(formName, title, fields(), undefined, undefined, {
		qualifiers: review ? [] : [getAllowListCheckNode(['txt'], ['text/plain'])],
		deferredActions: [getSaveToJcrActionNode()]
	}).then(({formId}) => {
		submitAsGuest(formId, value);
		runQuarantine(formId).then(report => {
			expect(report.processed, 'submissions processed by the run').to.have.length(1);
			expect(report.processed[0].state, 'state after the run').to.eq(review ? 'needsReview' : 'completed');
		});
	});
};

/**
 * The review digest of formidable-quarantine (tests/scenarios/quarantine.md, Q50 to Q54): after a run that moved
 * submissions of a site to review, one e-mail to the addresses of the site settings, with the form, the date and the
 * reason of each, and a link to the manager screen; never a submitted value or a file name. Mailpit is the mailbox, and
 * the provisioning of @jahia/cypress points the mail service of Jahia at it. The spec starts the run through "run now"
 * of the quarantine test module, as root.
 */
describe('Quarantine - 88 The review digest tells the addresses of a site that submissions entered review', () => {
	useFormidableSite();

	before(() => {
		// Named here, so that a mailbox that does not answer is not read as a mail that was not sent.
		cy.mailpitReady().should('be.true');
		enableModule(QUARANTINE_MODULE_ID, FORMIDABLE_TEST_SITE.key);
		setUploadsRequireQuarantine(false);
	});

	after(() => {
		setDigestAddresses([]);
	});

	it('Q50: a run that sends a submission to review mails one digest with its form, reason and link, and no value', () => {
		const to = recipient('q50-digest');
		const title = uniqueTitle('Digest review form');
		setDigestAddresses([to]);

		holdAndRun('digest-review-form', title, true, 'Ada Secret-Value');

		digestSentTo(to).then(mail => {
			expect(mail.subject, 'site of the subject').to.include(FORMIDABLE_TEST_SITE.key);
			expect(mail.subject, 'count of the subject').to.match(/(^|\D)1(\D|$)/);
			expect(mail.text, 'form of the submission').to.include(title);
			expect(mail.text, 'reason of the review').to.match(/\| [A-Z_]+\s*$/m);
			expect(mail.html, 'link to the manager screen, after the context path')
				.to.match(new RegExp(`href="https?://[^/"]+${escapeRegExp(contextPath() + MANAGER_SCREEN)}"`));
			for (const body of [mail.text, mail.html]) {
				expect(body, 'a submitted value').not.to.include('Secret-Value');
				expect(body, 'the name of the file').not.to.include(FILE_NAME);
				expect(body, 'the text of the file').not.to.include(FILE_TEXT);
			}
		});
	});

	it('Q51: a run that sends no submission to review mails nothing', () => {
		const to = recipient('q51-digest');
		const released = uniqueTitle('Digest released form');
		const reviewed = uniqueTitle('Digest control form');
		setDigestAddresses([to]);

		holdAndRun('digest-released-form', released, false, 'Grace');
		// the control: a later run that sends one to review mails the one digest of the address
		holdAndRun('digest-control-form', reviewed, true, 'Hedy');

		digestSentTo(to).then(mail => {
			expect(mail.text, 'form of the control').to.include(reviewed);
			expect(mail.text, 'form of the released submission').not.to.include(released);
		});
	});

	it('Q52: with no address in the site settings, a run that sends a submission to review mails nothing', () => {
		const silent = uniqueTitle('Digest silent form');
		const reviewed = uniqueTitle('Digest second control form');
		const to = recipient('q52-digest');
		setDigestAddresses([]);
		holdAndRun('digest-silent-form', silent, true, 'Ida');

		// the control: once the site has an address, the next digest arrives, and no mailbox holds the first form
		setDigestAddresses([to]);
		holdAndRun('digest-second-control-form', reviewed, true, 'Joan');
		digestSentTo(to).then(mail => {
			expect(mail.text, 'form of the control').to.include(reviewed);
			expect(mail.text, 'form of the site with no address').not.to.include(silent);
		});
		// the control of the search: the same phrase query finds the digest that names the second form
		cy.mailpitSearchEmails(`"${reviewed}"`).then(found => {
			expect(found.messages, 'mails that name the form of the control').to.have.length(1);
		});
		cy.mailpitSearchEmails(`"${silent}"`).then(found => {
			expect(found.messages, 'mails that name the form of the site with no address').to.have.length(0);
		});
	});

	it('Q53: the title of a form is escaped in the HTML of the digest', () => {
		const to = recipient('q53-digest');
		const marker = Date.now();
		const title = `<b>Digest ${marker}</b> & "escaped"`;
		setDigestAddresses([to]);

		holdAndRun('digest-escaped-form', title, true, 'Kay');

		digestSentTo(to).then(mail => {
			expect(mail.html, 'raw markup of the title').not.to.include(`<b>Digest ${marker}</b>`);
			expect(mail.html, 'escaped title').to.include(`&lt;b&gt;Digest ${marker}&lt;/b&gt; &amp; &quot;escaped&quot;`);
		});
	});

	it('Q54: the site settings refuse a value that is not an e-mail address and keep the list as it was', () => {
		const kept = recipient('q54-digest');
		setDigestAddresses([kept]);

		quarantineGraphql<unknown>(SET_ADDRESSES, {path: SITE_PATH, addresses: [kept, 'not an address']})
			.then(response => {
				expect(response.body.errors ?? [], 'refusal of the save').to.have.length.greaterThan(0);
			});

		quarantineGraphql<AddressesAnswer>(READ_ADDRESSES, {path: SITE_PATH}).then(response => {
			expect(response.body.errors ?? [], 'errors of the read').to.deep.eq([]);
			expect(response.body.data?.jcr?.nodeByPath?.property?.values, 'addresses after the refused save')
				.to.deep.eq([kept]);
		});
	});
});
