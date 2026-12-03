import {
	addUserToGroup,
	createGroup,
	createUser,
	deleteGroup,
	deleteUser,
	enableModule,
	getUserPath,
	grantRoles,
	publishAndWaitJobEnding
} from '@jahia/cypress';
import gql from 'graphql-tag';
import {
	FORMIDABLE_TEST_SITE,
	QUARANTINE_MANAGER_ROLE,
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
const PASSWORD = 'password';

/**
 * A suffix of this attempt for the users and the group: the user cache of Jahia can keep a name that an earlier attempt
 * deleted, and then refuses to create it again.
 */
const ATTEMPT = Date.now().toString(36);
/** The manager of Q50 to Q54: it holds the manager role on the site, and each test gives it a new address. */
const MANAGER = `digestManager${ATTEMPT}`;
/** Q54: a server user, member of a group of the site that holds the manager role. */
const MEMBER = `digestMember${ATTEMPT}`;
const MANAGERS_GROUP = `digestManagers${ATTEMPT}`;
/** Q54: a manager who turned the e-mail notifications off in their profile. */
const OPTED_OUT = `digestOptedOut${ATTEMPT}`;
/** Q54: an editor of the site, with no role of the quarantine. */
const EDITOR = `digestEditor${ATTEMPT}`;
const USERS = [MANAGER, MEMBER, OPTED_OUT, EDITOR];

/** The property of the site settings that chose the recipients before, kept hidden in the definitions and read by nothing. */
const SET_SITE_ADDRESSES = `mutation setDigestAddresses($path: String!, $addresses: [String]) {
	jcr {mutateNode(pathOrId: $path) {addMixins(mixins: ["fmdbqmix:quarantineSite"]) mutateProperty(name: "digestAddresses") {setValues(values: $addresses)}}}
}`;

interface UserPathAnswer {
	data?: {admin?: {userAdmin?: {user?: {node?: {path?: string}}}}};
}

/** An address that no earlier attempt wrote to: the mailbox keeps the mails of an earlier run, and of a retry. */
const recipient = (name: string): string => `${name}-${Date.now()}@formidable.test`;

/** A form title no earlier attempt used, so that a search of the mailbox finds the mails of this attempt alone. */
const uniqueTitle = (name: string): string => `${name} ${Date.now()}`;

interface DigestMail {
	to: string[];
	cc: string[];
	bcc: string[];
	subject: string;
	text: string;
	html: string;
}

/**
 * The path of the user. The lookup of a user that was just created can still answer none for a moment, from the cache
 * of the users: it is asked again, up to the given number of times.
 */
const userPath = (userName: string, attempts = 10): Cypress.Chainable<string> =>
	getUserPath(userName).then((answer: UserPathAnswer) => {
		const path = answer.data?.admin?.userAdmin?.user?.node?.path;
		if (path || attempts <= 1) {
			expect(path, `path of the user ${userName}`).to.be.a('string');
			return cy.wrap(path as string);
		}
		// eslint-disable-next-line cypress/no-unnecessary-waiting -- a pause between two tries, not a wait for an element
		cy.wait(500);
		return userPath(userName, attempts - 1);
	});

/** Sets a property of the profile of the user, or removes it. A user is read in the default workspace. */
const setUserProperty = (userName: string, name: string, value: string | null): void => {
	userPath(userName).then(path => {
		cy.apollo({
			mutation: value === null ?
				gql`mutation clearUserProperty($path: String!, $name: String!) {jcr {mutateNode(pathOrId: $path) {mutateProperty(name: $name) {delete}}}}` :
				gql`mutation setUserProperty($path: String!, $name: String!, $value: String) {jcr {mutateNode(pathOrId: $path) {mutateProperty(name: $name) {setValue(value: $value)}}}}`,
			variables: {path, name, value}
		});
	});
};

/** Sets the e-mail address in the profile of the user, or removes it. */
const setUserEmail = (userName: string, address: string | null): void => setUserProperty(userName, 'j:email', address);

/**
 * Creates a user, then gives it the address. A user created with an address fires the welcome rule of Jahia, whose
 * template fails on a user with no name when the mail service is on, and the creation is rolled back.
 */
const createUserWithEmail = (userName: string, address: string): void => {
	createUser(userName, PASSWORD);
	setUserEmail(userName, address);
};

/** The one digest sent to the address, with the recipients of its headers. */
const digestSentTo = (address: string): Cypress.Chainable<DigestMail> => {
	const query = `to:${address}`;
	cy.mailpitHasEmailsBySearch(query, 0, 1, MAIL_DELAY);
	return cy.mailpitSearchEmails(query).then(found => {
		expect(found.messages, `mails sent to ${address}`).to.have.length(1);
		return cy.mailpitGetMail(found.messages[0].ID);
	}).then(mail => ({
		to: (mail.To ?? []).map(one => one.Address),
		cc: (mail.Cc ?? []).map(one => one.Address),
		bcc: (mail.Bcc ?? []).map(one => one.Address),
		subject: mail.Subject,
		text: mail.Text,
		html: mail.HTML
	}));
};

/** No mail of the mailbox is sent to the address. */
const noMailTo = (address: string, who: string): void => {
	cy.mailpitSearchEmails(`to:${address}`).then(found => {
		expect(found.messages, `mails sent to ${who}`).to.have.length(0);
	});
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
 * submissions of a site to review, one e-mail to each manager of the site, with the form, the date and the reason of
 * each, and a link to the manager screen; never a submitted value or a file name. A manager holds the site role
 * formidable-quarantine-manager on the live site, directly or through a group. Mailpit is the mailbox, and the
 * provisioning of @jahia/cypress points the mail service of Jahia at it. The spec starts the run through "run now" of
 * the quarantine test module, as root.
 */
describe('Quarantine - 88 The review digest tells each manager of a site that submissions entered review', () => {
	useFormidableSite();

	before(() => {
		// Named here, so that a mailbox that does not answer is not read as a mail that was not sent.
		cy.mailpitReady().should('be.true');
		cy.login();
		enableModule(QUARANTINE_MODULE_ID, FORMIDABLE_TEST_SITE.key);
		setUploadsRequireQuarantine(false);
		createUser(MANAGER, PASSWORD);
		grantRoles(SITE_PATH, [QUARANTINE_MANAGER_ROLE], MANAGER, 'USER');
		// the digest reads the managers on the live site node: the grant applies once the site is published
		publishAndWaitJobEnding(SITE_PATH);
	});

	after(() => {
		cy.login();
		USERS.forEach(name => deleteUser(name));
		deleteGroup(MANAGERS_GROUP, FORMIDABLE_TEST_SITE.key);
	});

	it('Q50: a run that sends a submission to review mails one digest with its form, reason and link, and no value', () => {
		const to = recipient('q50-digest');
		const title = uniqueTitle('Digest review form');
		setUserEmail(MANAGER, to);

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
		setUserEmail(MANAGER, to);

		holdAndRun('digest-released-form', released, false, 'Grace');
		// the control: a later run that sends one to review mails the one digest of the address
		holdAndRun('digest-control-form', reviewed, true, 'Hedy');

		digestSentTo(to).then(mail => {
			expect(mail.text, 'form of the control').to.include(reviewed);
			expect(mail.text, 'form of the released submission').not.to.include(released);
		});
	});

	it('Q52: with no manager that has an address, a run that sends a submission to review mails nothing', () => {
		const silent = uniqueTitle('Digest silent form');
		const reviewed = uniqueTitle('Digest second control form');
		const to = recipient('q52-digest');
		setUserEmail(MANAGER, null);
		holdAndRun('digest-silent-form', silent, true, 'Ida');

		// the control: once the manager has an address, the next digest arrives, and no mailbox holds the first form
		setUserEmail(MANAGER, to);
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
		setUserEmail(MANAGER, to);

		holdAndRun('digest-escaped-form', title, true, 'Kay');

		digestSentTo(to).then(mail => {
			expect(mail.html, 'raw markup of the title').not.to.include(`<b>Digest ${marker}</b>`);
			expect(mail.html, 'escaped title').to.include(`&lt;b&gt;Digest ${marker}&lt;/b&gt; &amp; &quot;escaped&quot;`);
		});
	});

	it('Q54: each manager gets the digest alone, and the site settings name no recipient', () => {
		const direct = recipient('q54-manager');
		const member = recipient('q54-member');
		const optedOut = recipient('q54-opted-out');
		const editor = recipient('q54-editor');
		const outsider = recipient('q54-outsider');
		const title = uniqueTitle('Digest recipients form');
		setUserEmail(MANAGER, direct);
		createUserWithEmail(MEMBER, member);
		createGroup(MANAGERS_GROUP, false, FORMIDABLE_TEST_SITE.key);
		addUserToGroup(MEMBER, MANAGERS_GROUP, FORMIDABLE_TEST_SITE.key);
		grantRoles(SITE_PATH, [QUARANTINE_MANAGER_ROLE], MANAGERS_GROUP, 'GROUP');
		createUserWithEmail(OPTED_OUT, optedOut);
		setUserProperty(OPTED_OUT, 'emailNotificationsDisabled', 'true');
		grantRoles(SITE_PATH, [QUARANTINE_MANAGER_ROLE], OPTED_OUT, 'USER');
		createUserWithEmail(EDITOR, editor);
		grantRoles(SITE_PATH, ['editor'], EDITOR, 'USER');
		publishAndWaitJobEnding(SITE_PATH);

		// the attack of the review: an address written to the hidden property of the site settings, which nothing reads
		quarantineGraphql<unknown>(SET_SITE_ADDRESSES, {path: SITE_PATH, addresses: [outsider]}).then(response => {
			expect(response.body.errors ?? [], 'errors of the write of an outside address').to.deep.eq([]);
		});

		holdAndRun('digest-recipients-form', title, true, 'Lise');

		for (const address of [direct, member]) {
			digestSentTo(address).then(mail => {
				expect(mail.text, 'form of the digest').to.include(title);
				expect(mail.to, 'recipients of the To header').to.deep.eq([address]);
				expect([...mail.cc, ...mail.bcc], 'recipients of the copies').to.deep.eq([]);
			});
		}
		// the control of the searches below: they would find the digest of the form, which went to two managers
		cy.mailpitSearchEmails(`"${title}"`).then(found => {
			expect(found.messages, 'mails that name the form').to.have.length(2);
		});
		noMailTo(optedOut, 'a manager who turned the e-mail notifications off');
		noMailTo(editor, 'an editor with no role of the quarantine');
		noMailTo(outsider, 'an address of the site settings');
	});
});
