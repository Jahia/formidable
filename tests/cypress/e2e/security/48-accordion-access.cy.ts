import {addNode, createUser, deleteNode, deleteUser, grantRoles, jfaker} from '@jahia/cypress';
import {JContent} from '@jahia/jcontent-cypress/dist/page-object';
import {FORMS_JCONTENT_PATH, RESULTS_JCONTENT_PATH} from '../../support/constants';
import {FORMIDABLE_TEST_SITE} from '../../support/fixtures';
import {useFormidableSite} from './support';

const SITE = FORMIDABLE_TEST_SITE.key;
const SITE_PATH = `/sites/${SITE}`;

const newUser = (prefix: string) => ({
	name: `${prefix}_${jfaker.internet.username({safe: true})}`,
	password: jfaker.internet.password()
});

/**
 * The two entries of the Formidable accordion follow two permissions, formidableFormsAccess and
 * formidableResultsAccess, which the patch 01-grantFormidableAccordionAccess grants on the first install: Forms and
 * Results to the roles that write content, Results next to every jContentAccess. These tests open the accordion as
 * users who are not root, who holds every permission.
 */
describe('Security - 48 Access to the Formidable accordion', () => {
	useFormidableSite();

	const EDITOR = newUser('editor');
	/** The reviewer role holds jContentAccess on the site and writes no content: Results, and no Forms. */
	const REVIEWER = newUser('reviewer');
	const OUTSIDER = newUser('outsider');
	/** A role made after the patch ran, on the model of reviewer: jContent, and neither permission of the accordion. */
	const JCONTENT_ONLY_ROLE = `jcontent-only-${jfaker.internet.domainWord({safe: true})}`;

	/** Swaps the runner session for the user's, before any page is open. */
	const loginAs = (user: {name: string; password: string}) => {
		cy.logout();
		cy.login(user.name, user.password);
	};

	const accordionHeader = () => cy.get('section.moonstone-accordionItem header[aria-controls="formidable"]');
	// jContent paints late: the first query of a test waits for it.
	const formsEntry = () => cy.get('[data-sel-role="formidable-forms"]', {timeout: 60000});
	const resultsEntry = () => cy.get('[data-sel-role="formidable-results"]', {timeout: 60000});

	before(() => {
		cy.login();
		[EDITOR, REVIEWER, OUTSIDER].forEach(user => createUser(user.name, user.password));
		addNode({
			parentPathOrId: '/roles',
			name: JCONTENT_ONLY_ROLE,
			primaryNodeType: 'jnt:role',
			properties: [
				{name: 'j:roleGroup', value: 'edit-role'},
				{name: 'j:privilegedAccess', value: 'true', type: 'BOOLEAN'},
				{name: 'j:permissionNames', values: ['jcr:read_default']}
			],
			children: [{
				name: 'currentSite-access',
				primaryNodeType: 'jnt:externalPermissions',
				properties: [
					{name: 'j:path', value: 'currentSite'},
					{name: 'j:permissionNames', values: ['jContentAccess']}
				]
			}]
		});
		grantRoles(SITE_PATH, ['editor'], EDITOR.name, 'USER');
		grantRoles(SITE_PATH, ['reviewer'], REVIEWER.name, 'USER');
		grantRoles(SITE_PATH, [JCONTENT_ONLY_ROLE], OUTSIDER.name, 'USER');
	});

	after(() => {
		cy.login();
		[EDITOR, REVIEWER, OUTSIDER].forEach(user => deleteUser(user.name));
		deleteNode(`/roles/${JCONTENT_ONLY_ROLE}`);
	});

	it('shows Forms and Results to a site editor, who opens both', () => {
		loginAs(EDITOR);
		JContent.visit(SITE, 'en', FORMS_JCONTENT_PATH);
		formsEntry().should('be.visible');
		resultsEntry().should('be.visible');
		cy.get('.moonstone-header h1', {timeout: 60000}).should('have.text', 'Forms');

		resultsEntry().click();
		cy.url().should('contain', `/${RESULTS_JCONTENT_PATH}`);
		cy.get('[data-sel-role="form-results-empty"]', {timeout: 60000}).should('be.visible');
	});

	it('shows Results alone to a reviewer, and sends the address of Forms to Results', () => {
		loginAs(REVIEWER);
		JContent.visit(SITE, 'en', FORMS_JCONTENT_PATH);
		// Both entries come from one answer: once Results shows, Forms would show too.
		resultsEntry().should('be.visible');
		formsEntry().should('not.exist');
		cy.url().should('contain', `/${RESULTS_JCONTENT_PATH}`);
		cy.get('[data-sel-role="form-results-empty"]', {timeout: 60000}).should('be.visible');
	});

	it('draws no accordion for a user with neither permission, and names the permissions on its address', () => {
		loginAs(OUTSIDER);
		JContent.visit(SITE, 'en', FORMS_JCONTENT_PATH);
		// The page of the accordion answers first: the access is known, so the absences below mean a refusal.
		cy.get('[data-sel-role="formidable-no-access"]', {timeout: 60000})
			.should('be.visible')
			.and('contain', 'formidableFormsAccess')
			.and('contain', 'formidableResultsAccess');
		accordionHeader().should('not.exist');
		formsEntry().should('not.exist');
		resultsEntry().should('not.exist');
	});

	it('shows the error of a failed access query on the page, and keeps the accordion', () => {
		const FAILURE = 'The access check failed';
		// jContent sends its queries in batches, an array of operations: one answer of the batch changes.
		cy.intercept('POST', '**/modules/graphql', req => {
			const index = Array.isArray(req.body) ? req.body.findIndex(operation => operation.operationName === 'FormidableAccess') : -1;
			if (index >= 0) {
				req.continue(res => {
					res.body[index] = {errors: [{message: FAILURE}]};
				});
			}
		});
		loginAs(EDITOR);
		JContent.visit(SITE, 'en', FORMS_JCONTENT_PATH);
		// The answer of the server is the detail of a message that says what failed and what to do.
		cy.get('[data-sel-role="formidable-access-error"]', {timeout: 60000}).should('be.visible').and('contain', FAILURE)
			.and($error => expect($error.text().trim(), 'the text of the error').not.to.eq(FAILURE));
		cy.get('[data-sel-role="formidable-no-access"]').should('not.exist');
		accordionHeader().should('exist');
		formsEntry().should('not.exist');
		resultsEntry().should('not.exist');
	});
});
