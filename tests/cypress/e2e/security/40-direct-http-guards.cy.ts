import {
	createPublishedLiveFormPage,
	FORMIDABLE_TEST_SITE,
	getInputTextNode,
	setUploadLimits,
	UPLOAD_LIMITS_DEFAULT
} from '../../support/fixtures';
import {
	expectErrorResponse,
	expectSuccessResponse,
	FOREIGN_ORIGIN,
	postDirectMultipartSubmission,
	postDirectNonMultipartSubmission,
	useFormidableSite,
	withSameOriginHeaders
} from './support';

describe('Security - direct HTTP submission guards', () => {
	useFormidableSite();

	let publicFormId: string;
	let authenticatedFormId: string;
	let authenticatedLivePath: string;
	let captchaFormId: string;
	let authenticatedCaptchaFormId: string;

	before(() => {
		cy.login();

		createPublishedLiveFormPage(
			'security-public-form',
			'Security public form',
			[getInputTextNode({name: 'fullName', title: 'Full name'})]
		).then(({formId}) => {
			publicFormId = formId;
		});

		createPublishedLiveFormPage(
			'security-auth-form',
			'Security auth form',
			[getInputTextNode({name: 'fullName', title: 'Full name'})],
			'security-auth-form-page',
			'Security auth form page',
			{mixins: ['fmdbmix:requireAuthentication']}
		).then(({formId, livePath}) => {
			authenticatedFormId = formId;
			authenticatedLivePath = livePath;
		});

		createPublishedLiveFormPage(
			'security-captcha-form',
			'Security captcha form',
			[getInputTextNode({name: 'fullName', title: 'Full name'})],
			'security-captcha-form-page',
			'Security captcha form page',
			{mixins: ['fmdbmix:captcha']}
		).then(({formId}) => {
			captchaFormId = formId;
		});

		createPublishedLiveFormPage(
			'security-auth-captcha-form',
			'Security auth captcha form',
			[getInputTextNode({name: 'fullName', title: 'Full name'})],
			'security-auth-captcha-form-page',
			'Security auth captcha form page',
			{mixins: ['fmdbmix:requireAuthentication', 'fmdbmix:captcha']}
		).then(({formId}) => {
			authenticatedCaptchaFormId = formId;
		});

		cy.logout();
	});

	after(() => {
		cy.login();
		// Instance-global: restored whatever happened.
		setUploadLimits(UPLOAD_LIMITS_DEFAULT);
		cy.logout();
	});

	it('rejects a direct multipart POST when no same-origin signal is present', () => {
		cy.logout();

		postDirectMultipartSubmission({
			formId: publicFormId,
			fields: {fullName: 'Mallory'}
		}).then(response => {
			expectErrorResponse(response, 403, 'FMDB-011');
		});
	});

	it('rejects a direct multipart POST from a foreign origin', () => {
		cy.logout();

		postDirectMultipartSubmission({
			formId: publicFormId,
			fields: {fullName: 'Mallory'},
			headers: {Origin: FOREIGN_ORIGIN}
		}).then(response => {
			expectErrorResponse(response, 403, 'FMDB-011');
		});
	});

	it('accepts a same-origin direct multipart POST on a public form', () => {
		cy.logout();

		postDirectMultipartSubmission({
			formId: publicFormId,
			fields: {fullName: 'Alice'},
			headers: withSameOriginHeaders()
		}).then(response => {
			expectSuccessResponse(response);
		});
	});

	it('rejects non-multipart content before parsing the request body', () => {
		cy.logout();

		postDirectNonMultipartSubmission(publicFormId, withSameOriginHeaders())
			.then(response => {
				expectErrorResponse(response, 415, 'FMDB-001');
			});
	});

	it('rejects a multipart request when fid is missing', () => {
		cy.logout();

		postDirectMultipartSubmission({
			fields: {fullName: 'Mallory'},
			headers: withSameOriginHeaders()
		}).then(response => {
			expectErrorResponse(response, 400, 'FMDB-002');
		});
	});

	it('rejects a multipart request when fid is not a UUID', () => {
		cy.logout();

		postDirectMultipartSubmission({
			formId: 'not-a-uuid',
			fields: {fullName: 'Mallory'},
			headers: withSameOriginHeaders()
		}).then(response => {
			expectErrorResponse(response, 400, 'FMDB-002');
		});
	});

	it('rejects a multipart request when the form UUID does not resolve in live', () => {
		cy.logout();

		postDirectMultipartSubmission({
			formId: '11111111-1111-1111-1111-111111111111',
			fields: {fullName: 'Mallory'},
			headers: withSameOriginHeaders()
		}).then(response => {
			expectErrorResponse(response, 400, 'FMDB-004');
		});
	});

	it('rejects a request whose Content-Length is over the request limit, before reading it (scenario 2.5)', () => {
		const requestLimit = 4096;
		setUploadLimits({uploadMaxRequestSizeBytes: requestLimit});
		cy.logout();
		const oversized = () => postDirectMultipartSubmission({
			formId: publicFormId,
			fields: {fullName: 'M'.repeat(2 * requestLimit)},
			headers: withSameOriginHeaders()
		});

		// The configuration reaches the service a moment after the provisioning call returns.
		cy.waitUntil(() => oversized().then(response => response.status === 413),
			{timeout: 30000, interval: 1000, errorMsg: 'the lowered request limit never applied'});
		oversized().then(response => {
			expect(response.status).to.eq(413);
			// the one refusal of this spec that names a limit: the upload object says which, and nothing else
			expect(response.body).to.deep.equal({success: false, errorCode: 'FMDB-003', upload: {maxBytes: requestLimit}});
		});
		// the next tests of the spec send requests: they get the default limits back
		cy.login();
		setUploadLimits(UPLOAD_LIMITS_DEFAULT);
	});

	it('shows a line while authoring saying the form takes the submissions of signed-in visitors only', () => {
		cy.login();
		cy.request(`/cms/editframe/default/en/sites/${FORMIDABLE_TEST_SITE.key}/${authenticatedLivePath}`).its('body').then((body: string) => {
			const line = new DOMParser().parseFromString(body, 'text/html').querySelector('[data-fmdb-authoring="sign-in"]');
			expect(line, 'the sign-in line').not.to.equal(null);
			expect(line?.textContent).to.contain('Sign-in required').and.to.contain('anonymous visitor');
		});
		cy.logout();
	});

	it('rejects a guest direct submission on an authenticated form', () => {
		cy.logout();

		postDirectMultipartSubmission({
			formId: authenticatedFormId,
			fields: {fullName: 'Mallory'},
			headers: withSameOriginHeaders()
		}).then(response => {
			expectErrorResponse(response, 401, 'FMDB-009');
		});
	});

	it('rejects a CAPTCHA-protected form when server-side verification is not configured', () => {
		cy.logout();

		postDirectMultipartSubmission({
			formId: captchaFormId,
			fields: {fullName: 'Mallory'},
			headers: withSameOriginHeaders()
		}).then(response => {
			expectErrorResponse(response, 500, 'FMDB-005');
		});
	});

	it('still rejects an unconfigured CAPTCHA-protected form even when a token header is sent', () => {
		cy.logout();

		postDirectMultipartSubmission({
			formId: captchaFormId,
			fields: {fullName: 'Mallory'},
			headers: withSameOriginHeaders({
				'X-Formidable-Captcha-Token': 'fake-token'
			})
		}).then(response => {
			expectErrorResponse(response, 500, 'FMDB-005');
		});
	});

	it('rejects a guest on an auth-plus-captcha form before evaluating CAPTCHA', () => {
		cy.logout();

		postDirectMultipartSubmission({
			formId: authenticatedCaptchaFormId,
			fields: {fullName: 'Mallory'},
			headers: withSameOriginHeaders({
				'X-Formidable-Captcha-Token': 'fake-token'
			})
		}).then(response => {
			expectErrorResponse(response, 401, 'FMDB-009');
		});
	});
});
