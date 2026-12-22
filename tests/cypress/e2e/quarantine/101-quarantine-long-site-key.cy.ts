import {createSite, createUser, deleteSite, deleteUser, enableModule, grantRoles, publishAndWaitJobEnding} from '@jahia/cypress';
import {FORMIDABLE_MODULE_IDS} from '../../support/constants';
import {
	FORMIDABLE_TEST_SITE,
	QUARANTINE_MANAGER_ROLE,
	QUARANTINE_MODULE_ID,
	createFormNode,
	getRemoteStubCheckNode,
	getSaveToJcrActionNode
} from '../../support/fixtures';
import {expectSuccessResponse, postDirectMultipartSubmission, withSameOriginHeaders} from '../security/support';
import {
	STUB_FILE,
	fields,
	readHeldSubmissions,
	runQuarantine,
	setUploadsRequireQuarantine,
	submissionWithText
} from './support';

/** 70 characters that Jahia accepts in a site key by default: more than the 64 that the manager side once allowed. */
const SITE = 'quarantine-long-site-key-'.padEnd(70, 'x');
const SITE_PATH = `/sites/${SITE}`;
const FORM_NAME = 'quarantine-long-key-form';
const FORM_PATH = `${SITE_PATH}/contents/${FORM_NAME}`;
const QUARANTINE_PAGE = `/jahia/jcontent/${SITE}/en/apps/formidableQuarantine`;

const PASSWORD = 'quarLon' + 'gKey-Pw1';
const MANAGER = 'quarLongKeyManager';

const byRole = (role: string) => cy.get(`[data-sel-role="${role}"]`);

/**
 * The manager side accepts every site key that the run accepts (tests/scenarios/quarantine.md, Q69). Jahia limits the
 * characters of a site key, by default, and not its length: the run holds and checks the submissions of a site whose key
 * has 70 characters, and its manager lists and releases them on the screen.
 *
 * Q69 is a control scenario: on a build where the manager side allows 64 characters at most, the screen shows no row.
 */
describe('Quarantine - 101 A site key of more than 64 characters', () => {
	let formId: string;

	before(() => {
		cy.login();
		setUploadsRequireQuarantine(false);
		deleteSite(SITE);
		createSite(SITE, {...FORMIDABLE_TEST_SITE.config, serverName: 'quarantinelongkey'});
		FORMIDABLE_MODULE_IDS.forEach(moduleId => enableModule(moduleId, SITE));
		enableModule(QUARANTINE_MODULE_ID, SITE);
		createUser(MANAGER, PASSWORD);
		grantRoles(SITE_PATH, [QUARANTINE_MANAGER_ROLE], MANAGER, 'USER');
		// the API checks the permission on the live site node, which exists once the site is published
		publishAndWaitJobEnding(SITE_PATH);

		// one inconclusive file, which the run sends to review
		createFormNode(FORM_NAME, 'Quarantine long key form', fields(), {
			parentPath: `${SITE_PATH}/contents`,
			qualifiers: [getRemoteStubCheckNode()],
			deferredActions: [getSaveToJcrActionNode()]
		}).then(response => {
			formId = response?.data?.jcr?.addNode?.uuid;
			publishAndWaitJobEnding(FORM_PATH);
			cy.logout();
			postDirectMultipartSubmission({
				formId,
				body: submissionWithText('Ada', `${STUB_FILE.inconclusive}\nA claim of a long site key.`),
				headers: withSameOriginHeaders()
			}).then(expectSuccessResponse);
			cy.login();
			runQuarantine(formId, false, SITE).its('processed').should('have.length', 1);
		});
	});

	after(() => {
		cy.visit('/cms/logout', {failOnStatusCode: false});
		cy.login();
		deleteUser(MANAGER);
		deleteSite(SITE);
	});

	it('Q69: a manager of a site whose key has 70 characters lists and releases its submission (control)', () => {
		cy.logout();
		cy.login(MANAGER, PASSWORD);
		cy.visit(QUARANTINE_PAGE);
		cy.get('[data-sel-role="quarantine-app"]', {timeout: 60000}).should('exist');
		byRole('quarantine-row').should('have.length', 1);

		byRole('quarantine-open').first().click();
		byRole('quarantine-detail').should('exist');
		byRole('quarantine-action-release').click();
		byRole('quarantine-confirm-ok').click();
		byRole('quarantine-status').should('contain.text', 'Submission released');

		cy.visit('/cms/logout', {failOnStatusCode: false});
		cy.login();
		readHeldSubmissions(formId, SITE).then(held => {
			expect(held, 'the held submissions of the site').to.have.length(1);
			const release = held[0].audit.find(record => record.operation === 'release');
			expect(release?.user, 'user of the release').to.eq(MANAGER);
			expect(['releasing', 'completed'], 'state after the release').to.include(held[0].state);
		});
	});
});
