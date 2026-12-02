import {
	getInputFileNode,
	type InputFileData,
	setUploadLimits,
	UPLOAD_LIMITS_DEFAULT,
	type UploadLimits
} from '../../support/fixtures';
import {createPublishedLiveFormPage, visitLiveForm} from '../../support/fixtures/forms';
import type {Form} from '../../page-object';
import {useFormidableSite} from './support';

/**
 * The upload limits of a file field: what the browser checks at selection — the type, the size of each file and the
 * number of files — and what the visitor reads when the server refuses a request. The field limits are set on the field
 * node through GraphQL; the server limits through the provisioning API, restored after the spec.
 */

const PDF_TYPE = 'application/pdf';
const EXE_TYPE = 'application/x-msdownload';
/** A PDF named so its last extension is refused. */
const PDF_THEN_EXE = 'test.pdf.exe';
/** Bytes of no known type under the field's own extension: the content is refused. */
const EXE_THEN_PDF = 'test.exe.pdf';
const LIMITED_NAME = 'limitedDocs';
const EXTRA_NAME = 'extraDocs';
/** A PDF field of 0.5 MB and 2 files at most: 524288 bytes, shown "512 kB" in English and "512 ko" in French. */
const LIMITED: InputFileData = {
	name: LIMITED_NAME,
	title: 'Limited documents',
	accept: [PDF_TYPE],
	multiple: true,
	maxFileSizeMb: 0.5,
	maxFiles: 2
};
/** A second file field, with the server's limits only: the request limits sum the files of both. */
const EXTRA: InputFileData = {name: EXTRA_NAME, title: 'Extra documents', multiple: true};

const LIMIT_BYTES = 524_288;
const SMALL = 2_000;
const OVER = LIMIT_BYTES + 1;
const FIELD_ERROR = '.fmdb-validation-error';
const SUBMIT_ROUTE = '**/modules/formidable-engine/form-submit**';
// French puts one before a colon and inside its quotes
const NBSP = String.fromCodePoint(0xa0);
const SIZE_MESSAGE = 'The file "big.pdf" is too large. The maximum size is 512 kB.';
const COUNT_MESSAGE = 'You can add 2 files at most to this field.';

/** Bytes as Cypress hands them: its Buffer. */
type Bytes = ReturnType<typeof Cypress.Buffer.from>;

/** One file as a test builds it: real bytes, a name, the type the browser would give. */
interface TestFile {
	fileName: string;
	contents: Bytes;
	mimeType: string;
}

/** The bytes of the fixture PDF, read once: every PDF of the spec starts with them. */
let pdfHeader: Bytes;

/** Spaces read the same in every message, whatever space Intl puts between a number and its unit. */
const flat = (text: string): string => text.replaceAll(/\s+/g, ' ').trim();

/** A real PDF, padded to the size asked: Tika detects it by its header. */
const pdf = (fileName: string, size = SMALL): TestFile => ({
	fileName,
	contents: Cypress.Buffer.concat([pdfHeader, Cypress.Buffer.alloc(Math.max(0, size - pdfHeader.length), 0x20)]),
	mimeType: PDF_TYPE
});

/** Several PDFs of one size. */
const pdfs = (names: string[], size = SMALL): TestFile[] => names.map(name => pdf(name, size));

/** Bytes of no known type: what a renamed file holds. */
const randomBytes = (fileName: string, mimeType: string): TestFile => ({
	fileName,
	contents: Cypress.Buffer.from(Array.from({length: SMALL}, (_, i) => (i * 37 + 11) % 251)),
	mimeType
});

/** The visitor selects files in a field: the island checks them. */
const select = (form: Form, field: string, files: TestFile[]) =>
	form.getFileInput(field).getInput().selectFile(files.map(file => ({...file, lastModified: Date.now()})), {force: true});

const putFiles = ($input: JQuery, files: TestFile[]) => {
	const input = $input[0] as HTMLInputElement;
	const win = input.ownerDocument.defaultView!;
	const transfer = new win.DataTransfer();
	files.forEach(file => transfer.items.add(new win.File([new Uint8Array(file.contents)], file.fileName, {type: file.mimeType})));
	input.files = transfer.files;
	// the field holds an earlier refusal until its files change: what the change would lift, lifted here
	input.setCustomValidity('');
};

/**
 * Files put in a field without the change event, as a request that skips the browser's check: a page that kept old
 * limits in its cache, or a script.
 */
const inject = (form: Form, field: string, files: TestFile[]) =>
	form.getFileInput(field).getInput().then($input => putFiles($input, files));

interface DirectAnswer {
	status: number;
	body: {success: boolean; errorCode?: string; upload?: Record<string, unknown>};
}

const sendFrom = ($form: JQuery, parts: Array<[string, TestFile]>) => new Cypress.Promise<DirectAnswer>((resolve, reject) => {
	const formElement = $form[0] as HTMLFormElement;
	const win = formElement.ownerDocument.defaultView!;
	const data = new win.FormData();
	parts.forEach(([field, file]) => data.append(field, new win.Blob([new Uint8Array(file.contents)], {type: file.mimeType}), file.fileName));
	const xhr = new win.XMLHttpRequest();
	xhr.open('POST', formElement.getAttribute('action')!);
	xhr.withCredentials = true;
	xhr.onload = () => resolve({status: xhr.status, body: JSON.parse(xhr.responseText)});
	xhr.onerror = () => reject(new Error('the direct request failed'));
	xhr.send(data);
});

/**
 * A direct request to the form's endpoint, from the live page: a multipart body built by hand, sent with the page's
 * XMLHttpRequest, which carries the platform's CSRF token as the island's own request does. The answer is asserted.
 */
const postDirect = (form: Form, parts: Array<[string, TestFile]>, status: number, body: DirectAnswer['body']) =>
	form.get().then($form => sendFrom($form, parts)).then(answer => {
		expect(answer.status, `the status of ${body.errorCode}`).to.equal(status);
		expect(answer.body).to.deep.equal(body);
	});

/** A live form of the two file fields, published in English and French. */
const openForm = (slug: string, lang = 'en'): Cypress.Chainable<Form> =>
	createPublishedLiveFormPage(
		`upload-limits-${slug}`,
		'Upload limits form',
		[getInputFileNode(LIMITED), getInputFileNode(EXTRA)],
		`upload-limits-${slug}-page`,
		'Upload limits form',
		{
			properties: [{name: 'jcr:title', value: 'Formulaire des limites', language: 'fr'}],
			pageProperties: [{name: 'jcr:title', value: 'Formulaire des limites', language: 'fr'}],
			publishLanguages: ['en', 'fr']
		}
	).then(({livePath}) => {
		const form = visitLiveForm(livePath, lang);
		form.waitUntilHydrated();
		return cy.wrap(form, {log: false});
	});

const errorOf = (input: HTMLInputElement): HTMLElement | null => {
	const id = (input.getAttribute('aria-describedby') ?? '').split(' ').find(token => token.startsWith('fmdb-validation-error'));
	return id ? input.ownerDocument.getElementById(id) : null;
};

const expectFieldError = ($input: JQuery, text: string) => {
	const input = $input[0] as HTMLInputElement;
	expect(flat(input.validationMessage), 'the blocking validity').to.equal(text);
	expect(input.getAttribute('aria-invalid')).to.equal('true');
	expect(flat(errorOf(input)?.textContent ?? ''), 'the error under the field').to.equal(text);
};

/** The field is in error: its validity blocks the submission, and the message shows under it. */
const shouldShowFieldError = (form: Form, field: string, text: string) =>
	form.getFileInput(field).getInput().should($input => expectFieldError($input, text));

const expectValidField = ($input: JQuery) => {
	expect(($input[0] as HTMLInputElement).validity.valid).to.equal(true);
	expect($input.attr('aria-invalid')).to.equal(undefined);
};

const expectNotice = ($note: JQuery, lead: string, lines: string[]) => {
	expect($note.is('output'), 'a status region').to.equal(true);
	expect(flat($note.find('.fmdb-file-selection-lead').text())).to.equal(lead);
	expect($note.find('.fmdb-file-selection-problem').toArray().map(line => flat(line.textContent ?? ''))).to.deep.equal(lines);
};

/** The region of the field says what a selection left out. */
const shouldShowNotice = (form: Form, field: string, lead: string, lines: string[] = []) =>
	form.getFileInput(field).getSelectionNotice().should($note => expectNotice($note, lead, lines));

const expectMessage = ($message: JQuery, texts: string[]) => {
	texts.forEach(text => expect(flat($message.text())).to.contain(flat(text)));
	expect($message.text()).not.to.contain('An error occurred');
};

/** The box above the form holds the refusal's own sentence, with its code. */
const shouldShowFormError = (form: Form, texts: string[]) => {
	form.waitForSubmit();
	form.getErrorMessage().should($message => expectMessage($message, texts));
};

describe('Form fields - 230 Upload limits of a file field', () => {
	useFormidableSite();

	before(() => {
		cy.fixture('files/document.pdf', null).then((bytes: Bytes) => {
			pdfHeader = bytes;
		});
	});

	after(() => {
		cy.login();
		// Instance-global: restored whatever happened.
		setUploadLimits(UPLOAD_LIMITS_DEFAULT);
		cy.logout();
	});

	const withServerLimits = (limits: UploadLimits) => {
		setUploadLimits({...UPLOAD_LIMITS_DEFAULT, ...limits});
	};

	it('keeps the valid files at selection, and gives one line per problem: type, size and count', () => {
		openForm('selection').then(form => {
			const [a, b, c] = pdfs(['a.pdf', 'b.pdf', 'c.pdf']);
			select(form, LIMITED_NAME, [a, randomBytes('run.exe', EXE_TYPE), pdf('big.pdf', OVER), b, c]);

			form.getFileInput(LIMITED_NAME).shouldHaveSelectedFileCount(2).shouldHaveSelectedFile('a.pdf').shouldHaveSelectedFile('b.pdf');
			shouldShowNotice(form, LIMITED_NAME, '3 files were not added:', [
				'File ".exe" was ignored. Allowed formats: ".pdf".',
				SIZE_MESSAGE,
				COUNT_MESSAGE
			]);
			// files were kept: the field is valid, and the notice describes it
			form.getFileInput(LIMITED_NAME).getInput()
				.should(expectValidField)
				.and('have.attr', 'aria-describedby')
				.and('contain', 'selection-note');
		});
	});

	it('counts the files the field already keeps, and takes one again after a removal', () => {
		openForm('count').then(form => {
			const field = form.getFileInput(LIMITED_NAME);
			const [a, b, c] = pdfs(['a.pdf', 'b.pdf', 'c.pdf']);
			select(form, LIMITED_NAME, [a, b]);
			field.shouldHaveSelectedFileCount(2);
			select(form, LIMITED_NAME, [c]);
			field.shouldHaveSelectedFileCount(2);
			shouldShowNotice(form, LIMITED_NAME, '1 file was not added:', [COUNT_MESSAGE]);

			// the removal takes the focus to the next remove button, and says what it did
			field.removeSelectedFile(0);
			field.shouldHaveSelectedFileCount(1);
			cy.focused().should('have.class', 'fmdb-file-remove');
			shouldShowNotice(form, LIMITED_NAME, 'The file "a.pdf" was removed.');
			select(form, LIMITED_NAME, [c]);
			field.shouldHaveSelectedFileCount(2).shouldHaveSelectedFile('c.pdf');
		});
	});

	it('blocks the submission while the field kept no file, then sends once the files are right', () => {
		cy.intercept('POST', SUBMIT_ROUTE).as('submit');
		openForm('blocked').then(form => {
			select(form, LIMITED_NAME, [pdf('big.pdf', OVER)]);
			form.getFileInput(LIMITED_NAME).shouldHaveSelectedFileCount(0);
			shouldShowFieldError(form, LIMITED_NAME, SIZE_MESSAGE);
			// the region speaks the message; the error under the field shows it once
			form.getFileInput(LIMITED_NAME).getSelectionNotice().should('have.class', 'fmdb-file-selection-note-spoken');

			form.submit();
			cy.focused().should('have.attr', 'name', LIMITED_NAME);
			cy.get('@submit.all').should('have.length', 0);

			select(form, LIMITED_NAME, [pdf('fine.pdf')]);
			form.getFileInput(LIMITED_NAME).getInput().should(expectValidField);
			form.get().find(FIELD_ERROR).should('not.exist');
			form.submit();
			form.waitForSubmit().shouldHaveSubmissionMessage('Form submitted successfully!');
		});
	});

	it('refuses a double extension with real bytes at selection: the last extension decides', () => {
		openForm('double-browser').then(form => {
			select(form, LIMITED_NAME, [{...pdf(PDF_THEN_EXE), mimeType: EXE_TYPE}]);
			shouldShowFieldError(form, LIMITED_NAME, 'File ".exe" is not allowed. Allowed formats: ".pdf".');
		});
	});

	it('speaks French at selection: its units, its quotes and its no-break spaces', () => {
		openForm('french', 'fr').then(form => {
			select(form, LIMITED_NAME, [pdf('a.pdf'), pdf('gros.pdf', OVER)]);
			shouldShowNotice(form, LIMITED_NAME, '1 fichier n’a pas été ajouté :', [
				'Le fichier « gros.pdf » est trop volumineux. La taille maximale est de 512 ko.'
			]);
			form.getFileInput(LIMITED_NAME).getSelectionNotice()
				.should('contain.text', `ajouté${NBSP}:`)
				.and('contain.text', `«${NBSP}gros.pdf${NBSP}»`);
		});
	});

	it('answers a direct request with FMDB-019, FMDB-020 and FMDB-010, naming the field, the file and the limit', () => {
		openForm('direct-field').then(form => {
			postDirect(form, [[LIMITED_NAME, pdf('big.pdf', OVER)]], 413,
				{success: false, errorCode: 'FMDB-019', upload: {field: LIMITED_NAME, fileName: 'big.pdf', maxBytes: LIMIT_BYTES}});
			postDirect(form, pdfs(['a.pdf', 'b.pdf', 'c.pdf']).map(file => [LIMITED_NAME, file]), 400,
				{success: false, errorCode: 'FMDB-020', upload: {field: LIMITED_NAME, maxFiles: 2}});
			// real PDF bytes under a last extension the field refuses, and bytes of no type under its own extension
			postDirect(form, [[LIMITED_NAME, pdf(PDF_THEN_EXE)]], 400,
				{success: false, errorCode: 'FMDB-010', upload: {field: LIMITED_NAME, fileName: PDF_THEN_EXE}});
			postDirect(form, [[LIMITED_NAME, randomBytes(EXE_THEN_PDF, PDF_TYPE)]], 400,
				{success: false, errorCode: 'FMDB-010', upload: {field: LIMITED_NAME, fileName: EXE_THEN_PDF}});
		});
	});

	it('shows FMDB-019 under the field, focused, with the file name as text', () => {
		const hostile = '<img src=x onerror=alert(1)>.pdf';
		openForm('shown-019').then(form => {
			inject(form, LIMITED_NAME, [pdf(hostile, OVER)]);
			form.submit();
			shouldShowFieldError(form, LIMITED_NAME, `The file "${hostile}" is too large. The maximum size is 512 kB.`);
			form.get().find(`${FIELD_ERROR} img`).should('not.exist');
			cy.focused().should('have.attr', 'name', LIMITED_NAME);
			form.getErrorMessage().should('not.exist');
		});
	});

	it('shows FMDB-020 under the field', () => {
		openForm('shown-020').then(form => {
			inject(form, LIMITED_NAME, pdfs(['a.pdf', 'b.pdf', 'c.pdf']));
			form.submit();
			shouldShowFieldError(form, LIMITED_NAME, COUNT_MESSAGE);
		});
	});

	it('shows FMDB-010 under the field, for each double extension', () => {
		openForm('shown-010').then(form => {
			inject(form, LIMITED_NAME, [pdf(PDF_THEN_EXE)]);
			form.submit();
			shouldShowFieldError(form, LIMITED_NAME, 'The type of the file "test.pdf.exe" is not allowed. Allowed formats: ".pdf".');

			inject(form, LIMITED_NAME, [randomBytes(EXE_THEN_PDF, PDF_TYPE)]);
			form.submit();
			shouldShowFieldError(form, LIMITED_NAME, 'The type of the file "test.exe.pdf" is not allowed. Allowed formats: ".pdf".');
		});
	});

	it('answers FMDB-021 and shows the request limit above the form, in English and French', () => {
		withServerLimits({uploadMaxFileCount: 3});
		const [a, b, c, d] = pdfs(['a.pdf', 'b.pdf', 'c.pdf', 'd.pdf']);
		openForm('count-request').then(form => {
			postDirect(form, [[LIMITED_NAME, a], [LIMITED_NAME, b], [EXTRA_NAME, c], [EXTRA_NAME, d]], 400,
				{success: false, errorCode: 'FMDB-021', upload: {maxFiles: 3}});
			select(form, LIMITED_NAME, [a, b]);
			select(form, EXTRA_NAME, [c, d]);
			form.submit();
			shouldShowFormError(form, ['Too many files. You can send 3 files at most.', 'FMDB-021']);
		});
		openForm('count-request-fr', 'fr').then(form => {
			select(form, LIMITED_NAME, [a, b]);
			select(form, EXTRA_NAME, [c, d]);
			form.submit();
			shouldShowFormError(form, ['Trop de fichiers. Vous pouvez envoyer 3 fichiers au maximum.', `Code d'erreur${NBSP}: FMDB-021`]);
		});
	});

	it('answers FMDB-003 and shows the request limit above the form', () => {
		withServerLimits({uploadMaxRequestSizeBytes: 1_048_576});
		const [a, b, c] = pdfs(['a.pdf', 'b.pdf', 'c.pdf'], 500_000);
		openForm('size-request').then(form => {
			postDirect(form, [[LIMITED_NAME, a], [LIMITED_NAME, b], [EXTRA_NAME, c]], 413,
				{success: false, errorCode: 'FMDB-003', upload: {maxBytes: 1_048_576}});
			select(form, LIMITED_NAME, [a, b]);
			select(form, EXTRA_NAME, [c]);
			form.submit();
			shouldShowFormError(form, ['The files are too large together. Send smaller or fewer files.', 'FMDB-003']);
		});
	});

	it('answers FMDB-022 and shows a short line above the form', () => {
		withServerLimits({uploadMaxPartCount: 2});
		const [a, b, c] = pdfs(['a.pdf', 'b.pdf', 'c.pdf']);
		openForm('parts').then(form => {
			postDirect(form, [[LIMITED_NAME, a], [LIMITED_NAME, b], [EXTRA_NAME, c]], 413,
				{success: false, errorCode: 'FMDB-022', upload: {maxParts: 2}});
			select(form, LIMITED_NAME, [a, b]);
			select(form, EXTRA_NAME, [c]);
			form.submit();
			shouldShowFormError(form, ['The form sent too much data. Send fewer files, then try again.', 'FMDB-022']);
		});
	});
});
