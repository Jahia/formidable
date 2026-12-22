import {
	createPublishedLiveFormPage,
	getEmailContentActionNode,
	getInputFileNode,
	getInputTextNode,
	getSaveToJcrActionNode
} from '../../support/fixtures';
import {postDirectMultipartSubmission, withSameOriginHeaders} from '../security/support';
import {useFormidableSite} from '../support/useFormidableSite';
import {FILE_NAME, fields, setUploadsRequireQuarantine, submissionWithAFile, submissionWithText} from './support';

/** How long a mail may take from the action to the mailbox: the mail service queues it. */
const MAIL_DELAY = {timeout: 30000, interval: 500};

/** An address that no earlier attempt wrote to: the mailbox keeps the mails of an earlier run, and of a retry. */
const recipient = (name: string): string => `${name}-${Date.now()}@formidable.test`;

/**
 * The names of the attachments of the one mail sent to the address, and its text. Each attempt of a test sends to an
 * address of its own, so the mail of another test, of another spec or of an earlier run never answers for it.
 */
const mailSentTo = (address: string): Cypress.Chainable<{attachments: string[]; text: string; html: string}> => {
	const query = `to:${address}`;
	cy.mailpitHasEmailsBySearch(query, 0, 1, MAIL_DELAY);
	return cy.mailpitSearchEmails(query).then(found => {
		expect(found.messages, `mails sent to ${address}`).to.have.length(1);
		return cy.mailpitGetMail(found.messages[0].ID);
	}).then(mail => ({
		attachments: mail.Attachments.map(attachment => attachment.FileName),
		text: mail.Text,
		html: mail.HTML
	}));
};

/** The name and the size in bytes of each attachment of the one mail sent to the address, in the order of the mail. */
const attachmentsSentTo = (address: string): Cypress.Chainable<Array<{name: string; size: number}>> => {
	const query = `to:${address}`;
	cy.mailpitHasEmailsBySearch(query, 0, 1, MAIL_DELAY);
	return cy.mailpitSearchEmails(query).then(found => {
		expect(found.messages, `mails sent to ${address}`).to.have.length(1);
		return cy.mailpitGetMail(found.messages[0].ID);
	}).then(mail => mail.Attachments.map(attachment => ({name: attachment.FileName, size: attachment.Size})));
};

/**
 * Four text files whose attachment names collide two by two: the same name twice, and two names that differ only by
 * an accented letter, which the attachment name turns into '_'. Each file has a length of its own, so the size of an
 * attachment tells which file it carries.
 */
const SAME_NAME_FILES = [
	{field: 'firstScan', name: 'scan.txt', text: 'A'.repeat(11)},
	{field: 'secondScan', name: 'scan.txt', text: 'B'.repeat(22)},
	{field: 'firstStatement', name: 'relev\u00e9.txt', text: 'C'.repeat(33)},
	{field: 'secondStatement', name: 'relev\u00e8.txt', text: 'D'.repeat(44)}
];
const SAME_NAME_BOUNDARY = '----FormidableSameNameBoundary';

/** A submission of the text field and of each file of SAME_NAME_FILES in its own field, as a browser posts it. */
const submissionWithSameNames = (fullName: string): string =>
	`--${SAME_NAME_BOUNDARY}\r\n`
	+ 'Content-Disposition: form-data; name="fullName"\r\n\r\n'
	+ `${fullName}\r\n`
	+ SAME_NAME_FILES.map(file => `--${SAME_NAME_BOUNDARY}\r\n`
		+ `Content-Disposition: form-data; name="${file.field}"; filename="${file.name}"\r\n`
		+ 'Content-Type: text/plain\r\n\r\n'
		+ `${file.text}\r\n`).join('')
	+ `--${SAME_NAME_BOUNDARY}--\r\n`;

/** A text file of 2 MiB: over an attachment limit of 1 MB, and under the server file limit. */
const TWO_MIB_TEXT = 'A'.repeat(2 * 1024 * 1024);

/**
 * The line of the body about a file left out, per language: the text part as the bundle writes it, the HTML part
 * escaped by the engine (escapeHtml4, which names the accented letters and the French quotes).
 */
const LEFT_OUT_LINES = [
	{
		lang: 'en',
		text: `The file "${FILE_NAME}" was not attached to this e-mail because of its size.`,
		html: `The file &quot;${FILE_NAME}&quot; was not attached to this e-mail because of its size.`
	},
	{
		lang: 'fr',
		text: `Le fichier \u00ab\u00a0${FILE_NAME}\u00a0\u00bb n'a pas \u00e9t\u00e9 joint \u00e0 cet email en raison de sa taille.`,
		html: `Le fichier &laquo;&nbsp;${FILE_NAME}&nbsp;&raquo; n'a pas &eacute;t&eacute; joint &agrave; cet email en raison de sa taille.`
	}
];

/**
 * The hold of the uploads, as an e-mail action sees it (tests/scenarios/quarantine.md). The e-mail content action is
 * asked to attach the files in every test: what it attaches is what the engine handed it. Mailpit is the mailbox, and
 * the provisioning of @jahia/cypress points the mail service of Jahia at it. The sample hold of the samples module
 * releases a held submission inside the request.
 */
describe('Quarantine - 96 The e-mail of a form carries its uploads only after release', () => {
	useFormidableSite();

	before(() => {
		// Named here, so that a mailbox that does not answer is not read as a mail that was not sent.
		cy.mailpitReady().should('be.true');
		setUploadsRequireQuarantine(false);
	});

	after(() => {
		setUploadsRequireQuarantine(false);
	});

	it('Q06: with the switch on, the e-mail on submission carries no attachment, and the e-mail after release carries it', () => {
		const onSubmission = recipient('q06-on-submission');
		const afterRelease = recipient('q06-after-release');
		createPublishedLiveFormPage('held-mail-form', 'Held mail form', fields(), undefined, undefined, {
			actions: [getEmailContentActionNode({name: 'mailOnSubmission', to: onSubmission, attachFiles: true})],
			deferredActions: [getEmailContentActionNode({name: 'mailAfterRelease', to: afterRelease, attachFiles: true})]
		}).then(({formId}) => {
			cy.logout();
			postDirectMultipartSubmission({formId, body: submissionWithAFile('Ada'), headers: withSameOriginHeaders()})
				.its('status').should('eq', 200);
		});

		mailSentTo(onSubmission).then(mail => {
			expect(mail.text, 'values in the mail on submission').to.include('Ada');
			expect(mail.attachments, 'attachments of the mail on submission').to.deep.equal([]);
		});
		mailSentTo(afterRelease).then(mail => {
			expect(mail.attachments, 'attachments of the mail after release').to.deep.equal([FILE_NAME]);
		});
	});

	it('Q14: a form with the switch off still attaches its file to the e-mail', () => {
		const to = recipient('q14-plain');
		createPublishedLiveFormPage('plain-mail-form', 'Plain mail form', fields(), undefined, undefined, {
			actions: [
				getSaveToJcrActionNode(),
				getEmailContentActionNode({to, attachFiles: true})
			]
		}).then(({formId}) => {
			cy.logout();
			postDirectMultipartSubmission({formId, body: submissionWithAFile('Grace'), headers: withSameOriginHeaders()})
				.its('status').should('eq', 200);
		});

		mailSentTo(to).then(mail => {
			expect(mail.text, 'values in the mail').to.include('Grace');
			expect(mail.attachments, 'attachments of the mail').to.deep.equal([FILE_NAME]);
		});
	});

	it('Q15: with a mandatory quarantine, the e-mail of a form with the switch off carries no attachment', () => {
		const to = recipient('q15-mandatory');
		setUploadsRequireQuarantine(true);
		createPublishedLiveFormPage('mandatory-mail-form', 'Mandatory mail form', fields(), undefined, undefined, {
			actions: [
				getSaveToJcrActionNode(),
				getEmailContentActionNode({to, attachFiles: true})
			]
		}).then(({formId}) => {
			cy.logout();
			postDirectMultipartSubmission({formId, body: submissionWithAFile('Hedy'), headers: withSameOriginHeaders()})
				.its('status').should('eq', 200);
		});

		mailSentTo(to).then(mail => {
			expect(mail.text, 'values in the mail').to.include('Hedy');
			expect(mail.attachments, 'attachments of the mail').to.deep.equal([]);
		});
	});

	LEFT_OUT_LINES.forEach(({lang, text, html}) => {
		it(`Q63: a file over the attachment limit is left out, and the e-mail names it (${lang})`, () => {
			const to = recipient(`q63-left-out-${lang}`);
			// Q15 leaves the quarantine mandatory until the end of the spec: this form hands its file to the action.
			setUploadsRequireQuarantine(false);
			createPublishedLiveFormPage(`left-out-mail-form-${lang}`, 'Left-out mail form', fields(), undefined, undefined, {
				actions: [getEmailContentActionNode({to, attachFiles: true, maxAttachmentSizeMb: 1})]
			}).then(({formId}) => {
				cy.logout();
				postDirectMultipartSubmission({formId, body: submissionWithText('Ada', TWO_MIB_TEXT), headers: withSameOriginHeaders(), lang})
					.its('status').should('eq', 200);
			});

			mailSentTo(to).then(mail => {
				expect(mail.attachments, 'attachments of the mail').to.deep.equal([]);
				expect(mail.text, 'line of the text part').to.include(text);
				expect(mail.html, 'line of the HTML part').to.include(html);
				expect(mail.html, 'no link in the HTML part').not.to.include('href');
			});
		});
	});

	it('Q67: files with the same attachment name are all attached after release, each under a name of its own', () => {
		const to = recipient('q67-same-names');
		// Q15 leaves the quarantine mandatory until the end of the spec: this form hands its files to the action.
		setUploadsRequireQuarantine(false);
		const sameNameFields = [
			getInputTextNode({name: 'fullName', title: 'Full name'}),
			...SAME_NAME_FILES.map(file => getInputFileNode({name: file.field, title: file.field}))
		];
		createPublishedLiveFormPage('same-names-mail-form', 'Same names mail form', sameNameFields, undefined, undefined, {
			deferredActions: [getEmailContentActionNode({name: 'mailAfterRelease', to, attachFiles: true})]
		}).then(({formId}) => {
			cy.logout();
			postDirectMultipartSubmission({formId, body: submissionWithSameNames('Ada'), headers: withSameOriginHeaders()})
				.its('status').should('eq', 200);
		});

		attachmentsSentTo(to).then(attachments => {
			const names = attachments.map(attachment => attachment.name);
			expect(names, 'attachments of the mail after release').to.have.length(SAME_NAME_FILES.length);
			expect(new Set(names.map(name => name.toLowerCase())).size, 'distinct attachment names').to.eq(names.length);
			expect(names.slice(0, 2), 'the two scan.txt files').to.deep.equal(['scan.txt', 'scan (2).txt']);
			// The accented letter becomes '_', or one '_' per byte if the server reads the name in another charset:
			// either way both names collide, and the second one is numbered.
			expect(names[2], 'the first statement').to.match(/^relev_+\.txt$/);
			expect(names[3], 'the second statement').to.eq(names[2].replace(/\.txt$/, ' (2).txt'));
			attachments.forEach((attachment, index) => {
				expect(attachment.size, `size of ${attachment.name}`).to.eq(SAME_NAME_FILES[index].text.length);
			});
		});
	});
});
