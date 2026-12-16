import gql from 'graphql-tag';
import {addNode, deleteNode, publishAndWaitJobEnding} from '@jahia/cypress';
import {ContentEditor, JContent} from '@jahia/jcontent-cypress/dist/page-object';
import {
	CONTENT_PATH,
	FORMS_JCONTENT_PATH,
	FORMS_PATH,
	RESULTS_JCONTENT_PATH,
	RESULTS_PAGE,
	SITE_HOME_PATH
} from '../../support/constants';
import {
	createFormNode,
	createPublishedLiveFormPage,
	FORMIDABLE_TEST_SITE,
	getInputTextNode,
	getLatestLiveFormSubmission,
	getSaveToJcrActionNode,
	visitLiveForm
} from '../../support/fixtures';
import {postDirectMultipartSubmission, withSameOriginHeaders} from '../security/support';
import {useFormidableSite} from '../support/useFormidableSite';

const SITE = FORMIDABLE_TEST_SITE.key;
const FORMS_PAGE = `/jahia/jcontent/${SITE}/en/${FORMS_JCONTENT_PATH}`;
const OLD_RESULTS_ROUTE = `/jahia/jcontent/${SITE}/en/apps/formidableResults`;

const LISTED_FORMS = [
	{name: 'accordion-contact', title: 'Accordion contact'},
	{name: 'accordion-survey', title: 'Accordion survey'}
];
/** The title New form is given: the Content Editor names the node after it. */
const NEW_FORM = {name: 'subscription', title: 'Subscription'};
const AUTHORED_FORM = {name: 'accordion-authoring', title: 'Accordion authoring', step: 'Your details', field: 'Full name'};
const REFERENCED_FORM = {name: 'accordion-referenced', title: 'Accordion referenced'};
const REFRESHED_FORM = {name: 'accordion-refreshed', title: 'Accordion refreshed'};
/** A page whose area takes the reference: created empty, as an editor finds a new page. */
const PAGE = {name: 'accordion-page', title: 'Accordion page'};
const PAGE_PATH = `${SITE_HOME_PATH}/${PAGE.name}`;
const AREA_PATH = `${PAGE_PATH}/pagecontent`;

const ACTIVE_FRAME = 'iframe[data-sel-role="page-builder-frame-active"]';

/**
 * The elements of the Page Builder frame on show, once it holds them: the Page Builder swaps two frames on a
 * refresh, so each call queries the active one again.
 */
const inPageBuilder = (selector: string): Cypress.Chainable<JQuery<HTMLElement>> =>
	cy.get(ACTIVE_FRAME, {timeout: 60000})
		.should($frame => expect($frame.contents().find(selector), selector).to.have.length.greaterThan(0))
		.then($frame => cy.wrap($frame.contents().find(selector) as JQuery<HTMLElement>));

/** The create button of that label, in the Page Builder: one per type a list declares, "New <type>". */
const createButton = (label: string) => inPageBuilder(`[jahiatype="createbuttons"] .moonstone-button:contains("${label}")`).first();

const frameFormShouldContain = (text: string) => {
	cy.get(ACTIVE_FRAME, {timeout: 60000}).should($frame => {
		expect($frame.contents().find('form').text()).to.contain(text);
	});
};

const CREATABLE_TYPES = gql`
	query accordionCreatableTypes($path: String!) {
		forms {
			contentTypesAsTree(uuidOrPath: $path, uiLocale: "en") {
				name
				children {
					name
					children {
						name
					}
				}
			}
		}
	}
`;

type TypeTreeEntry = {name: string; children?: TypeTreeEntry[] | null};

/** The leaves of the tree: the types, without the categories that group them. */
const typeNamesOf = (entries: TypeTreeEntry[] = []): string[] =>
	entries.flatMap(entry => (entry.children?.length ? typeNamesOf(entry.children) : [entry.name]));

/** The types the content type selector offers under a node, as jContent asks for them. */
const creatableTypes = (path: string): Cypress.Chainable<string[]> =>
	cy.apollo({query: CREATABLE_TYPES, variables: {path}})
		.then((response: {data?: {forms?: {contentTypesAsTree?: TypeTreeEntry[]}}}) => {
			expect(response, 'the query answers with no error').not.to.be.instanceOf(Error);
			return typeNamesOf(response?.data?.forms?.contentTypesAsTree ?? []);
		});

/** An addNode of a form under a parent, as a script or an import would do it: the messages of the GraphQL errors, if any. */
const addFormUnder = (parentPath: string, name: string): Cypress.Chainable<string[]> =>
	cy.request({
		method: 'POST',
		url: '/modules/graphql',
		headers: withSameOriginHeaders(),
		failOnStatusCode: false,
		body: {
			query: `mutation addForm($parent: String!, $name: String!) { jcr {
				addNode(parentPathOrId: $parent, name: $name, primaryNodeType: "fmdb:form") { uuid } } }`,
			variables: {parent: parentPath, name}
		}
	}).then(response => {
		expect(response.status, 'the status of the mutation').to.eq(200);
		const errors = (response.body as {errors?: Array<{message?: string}>}).errors ?? [];
		return cy.wrap(errors.map(error => error.message ?? ''), {log: false});
	});

/**
 * Removes the results of the site in live: its Results page is then empty, whatever ran before. The query names
 * the site, because the results root is not in live before the first submission.
 */
const clearResults = () =>
	cy.apollo({
		query: gql`
			query accordionResults($query: String!) {
				jcr(workspace: LIVE) {
					nodesByQuery(query: $query, queryLanguage: SQL2) {
						nodes {
							path
						}
					}
				}
			}
		`,
		variables: {query: `SELECT * FROM [fmdb:formResults] AS entry WHERE ISDESCENDANTNODE(entry, '/sites/${SITE}')`}
	}).then((response: {data?: {jcr?: {nodesByQuery?: {nodes?: Array<{path: string}>}}}}) => {
		expect(response, 'the query answers with no error').not.to.be.instanceOf(Error);
		(response?.data?.jcr?.nodesByQuery?.nodes ?? []).forEach(entry => deleteNode(entry.path, 'LIVE'));
	});

/** The repository refuses the child: one error, which names the constraint of the parent's type. */
const expectChildRefused = (messages: string[]) => {
	expect(messages).to.have.length(1);
	expect(messages[0]).to.contain('ConstraintViolationException');
};

/** The primary types of the nodes a form holds. */
const typesInForm = (formPath: string): Cypress.Chainable<string[]> =>
	cy.apollo({
		query: gql`
			query accordionFormContent($path: String!) {
				jcr {
					nodeByPath(path: $path) {
						descendants {
							nodes {
								primaryNodeType {
									name
								}
							}
						}
					}
				}
			}
		`,
		variables: {path: formPath}
	}).then((response: {data?: {jcr?: {nodeByPath?: {descendants?: {nodes?: Array<{primaryNodeType: {name: string}}>}}}}}) =>
		(response?.data?.jcr?.nodeByPath?.descendants?.nodes ?? []).map(node => node.primaryNodeType.name));

/** The forms the references of an area point to, by uuid. */
const referencedFormsIn = (areaPath: string): Cypress.Chainable<string[]> =>
	cy.apollo({
		query: gql`
			query accordionAreaReferences($path: String!) {
				jcr {
					nodeByPath(path: $path) {
						children(typesFilter: {types: ["fmdb:formReference"]}) {
							nodes {
								target: property(name: "j:node") {
									value
								}
							}
						}
					}
				}
			}
		`,
		variables: {path: areaPath}
	}).then((response: {data?: {jcr?: {nodeByPath?: {children?: {nodes?: Array<{target?: {value?: string} | null}>}}}}}) =>
		(response?.data?.jcr?.nodeByPath?.children?.nodes ?? []).map(node => node.target?.value ?? ''));

/**
 * The Formidable accordion of jContent (issue #502): Forms is jContent's own route on /sites/<site>/formidable/forms,
 * which the import of the engine puts on each site, and jContent's create action makes forms there; a form opens in
 * the Page Builder, Results holds the Results page that the Additional accordion held. A form is no longer
 * droppable: a page shows one through a form reference, whose picker opens on the Forms of the accordion.
 */
describe('Actions - 91 The Formidable accordion of jContent', () => {
	useFormidableSite();

	before(() => {
		addNode({
			parentPathOrId: SITE_HOME_PATH,
			name: PAGE.name,
			primaryNodeType: 'jnt:page',
			properties: [
				{name: 'jcr:title', value: PAGE.title, language: 'en'},
				{name: 'j:templateName', value: 'simple'}
			],
			children: [{name: 'pagecontent', primaryNodeType: 'jnt:contentList', properties: []}]
		});
		publishAndWaitJobEnding(PAGE_PATH);
	});

	it('lists the forms folder in jContent\'s own table, where New Form creates a form', () => {
		// The import of the engine put the folder on the site, with its title, and empty: jContent says so.
		const jcontent = JContent.visit(SITE, 'en', FORMS_JCONTENT_PATH);
		cy.get('[data-sel-role="formidable-forms"]', {timeout: 60000}).should('be.visible');
		cy.get('[data-sel-role="formidable-results"]').should('be.visible');
		cy.get('.moonstone-header h1', {timeout: 60000}).should('have.text', 'Forms');
		cy.get('[data-type="emptyZone"]').should('be.visible');

		LISTED_FORMS.forEach(form => createFormNode(form.name, form.title, [getInputTextNode({name: 'fullName', title: 'Full name'})]));
		JContent.visit(SITE, 'en', FORMS_JCONTENT_PATH);
		LISTED_FORMS.forEach(form => jcontent.getTable().getRowByLabel(form.title).get().should('be.visible'));

		// The folder takes forms only: jContent's create action offers one button, New Form, on the Content Editor.
		jcontent.getHeaderActionButton('fmdb:form').click();
		const contentEditor = new ContentEditor();
		contentEditor.getSmallTextField('fmdb:form_jcr:title', false).addNewValue(NEW_FORM.title);
		contentEditor.create();
		jcontent.getTable().getRowByLabel(NEW_FORM.title).get().should('be.visible');
	});

	it('opens a form of the list in the Page Builder, where a step and a field are added with its boxes', () => {
		const formPath = `${FORMS_PATH}/${AUTHORED_FORM.name}`;
		createFormNode(AUTHORED_FORM.name, AUTHORED_FORM.title);

		// As any row of jContent: a double-click opens it.
		JContent.visit(SITE, 'en', FORMS_JCONTENT_PATH).getTable().getRowByLabel(AUTHORED_FORM.title).get().dblclick();
		cy.url().should('contain', `/${FORMS_JCONTENT_PATH}/${AUTHORED_FORM.name}`);
		inPageBuilder(`[jahiatype="mainmodule"][path="${formPath}"]`).should('exist');

		// One step type: the create button of the field list opens the Content Editor on it directly.
		createButton('New Form step').click();
		const stepEditor = new ContentEditor();
		stepEditor.getSmallTextField('fmdb:step_jcr:title', false).addNewValue(AUTHORED_FORM.step);
		stepEditor.create();
		frameFormShouldContain(AUTHORED_FORM.step);

		// Many field types: the create button opens the type selector first.
		createButton('New Form field').click();
		new JContent().getCreateContent().getContentTypeSelector()
			.searchForContentType('fmdb:inputText')
			.selectContentType('fmdb:inputText')
			.create();
		const fieldEditor = new ContentEditor();
		fieldEditor.getSmallTextField('fmdb:inputText_jcr:title', false).addNewValue(AUTHORED_FORM.field);
		fieldEditor.create();
		frameFormShouldContain(AUTHORED_FORM.field);

		typesInForm(formPath).should('include', 'fmdb:step').and('include', 'fmdb:inputText');
	});

	it('shows the Results page under Results, and the old admin route entry is gone', () => {
		cy.visit(FORMS_PAGE);
		cy.get('[data-sel-role="formidable-results"]', {timeout: 60000}).click();
		cy.url().should('contain', `/${RESULTS_JCONTENT_PATH}`);
		cy.get('[data-sel-role="form-results-empty"], [data-sel-role="form-results-list"]', {timeout: 60000}).should('be.visible');

		// The Additional accordion lists its apps by key: formidableResults is no longer one of them. The header of
		// the Formidable accordion tells jContent and the module's extensions are loaded.
		cy.visit(OLD_RESULTS_ROUTE);
		cy.get('section.moonstone-accordionItem header[aria-controls="formidable"]', {timeout: 60000}).should('exist');
		// The registry is where the entry and its route came from: the engine registered its accordion, and no admin route.
		cy.window().then(win => {
			const {registry} = (win as unknown as {jahia: {uiExtender: {registry: {get: (type: string, key: string) => unknown}}}}).jahia.uiExtender;
			expect(registry.get('accordionItem', 'formidable'), 'the accordion of the engine').to.exist;
			expect(registry.get('adminRoute', 'formidableResults'), 'the admin route of the Results page').to.be.undefined;
		});
		cy.get('[data-sel-role="formidableResults"]').should('not.exist');
		cy.get('[data-sel-role="form-results-empty"], [data-sel-role="form-results-list"]').should('not.exist');
	});

	it('offers a form reference in a page area, never a form, which the repository refuses there too', () => {
		creatableTypes(AREA_PATH).should('include', 'fmdb:formReference').and('not.include', 'fmdb:form');
		// Neither an area nor a content folder takes a form any more: their children must be droppable.
		addFormUnder(AREA_PATH, 'dropped-form').should(expectChildRefused);
		addFormUnder(CONTENT_PATH, 'foldered-form').should(expectChildRefused);
		// The forms folder does, and it takes nothing else.
		addFormUnder(FORMS_PATH, 'scripted-form').should('be.empty');
		creatableTypes(FORMS_PATH).should('deep.equal', ['fmdb:form']);
		deleteNode(`${FORMS_PATH}/scripted-form`);
	});

	it('says on the Forms page that jContent provides no content route, when jContent registers none', () => {
		cy.visit(RESULTS_PAGE);
		cy.get('[data-sel-role="formidable-forms"]', {timeout: 60000}).should('be.visible');
		// The route of the accordion reads jContent's registry at each render: the entry loses its route before Forms opens.
		cy.window().then(win => {
			const {registry} = (win as unknown as {jahia: {uiExtender: {registry: {get: (type: string, key: string) => {routeComponent?: unknown}}}}}).jahia.uiExtender;
			delete registry.get('accordionItem', 'renderDefaultContentTrees').routeComponent;
		});
		cy.get('[data-sel-role="formidable-forms"]').click();
		cy.get('[data-sel-role="formidable-no-content-route"]', {timeout: 60000}).should('be.visible');
	});

	it('shows the first results of a site when Refresh is clicked on the empty Results page', () => {
		// No form of the site has a result, whatever ran before.
		clearResults();
		createPublishedLiveFormPage(
			REFRESHED_FORM.name,
			REFRESHED_FORM.title,
			[getInputTextNode({name: 'fullName', title: 'Full name'})],
			undefined,
			undefined,
			{actions: [getSaveToJcrActionNode()]}
		).then(info => {
			// The page is empty, and it keeps Refresh.
			cy.visit(RESULTS_PAGE);
			cy.get('[data-sel-role="form-results-empty"]', {timeout: 60000}).should('be.visible');

			// From here, each read of the list counts. jContent sends its queries in batches, an array of operations.
			let listReads = 0;
			cy.intercept('POST', '**/modules/graphql', req => {
				const operations: Array<{operationName?: string}> = Array.isArray(req.body) ? req.body : [req.body];
				if (operations.some(operation => operation?.operationName === 'GetFormResultsList')) {
					listReads += 1;
					req.alias = 'resultsList';
				}
			});

			// A visitor's submission (anonymous: a logged-in submitter is refused by the CSRF guard); the editor logs back in after.
			cy.logout();
			postDirectMultipartSubmission({formId: info.formId, fields: {fullName: 'First Visitor'}, headers: withSameOriginHeaders()})
				.its('status').should('eq', 200);
			cy.login();

			// The page read no list since the submission and is still empty: the entry can only come from Refresh.
			cy.get('[data-sel-role="form-results-empty"]').should('be.visible');
			cy.then(() => expect(listReads, 'the reads of the list before Refresh').to.eq(0));
			cy.get('[data-sel-role="refresh-results"]').click();
			cy.wait('@resultsList');
			cy.get(`[data-sel-role="form-results-entry"][data-sel-name="${REFRESHED_FORM.name}"]`, {timeout: 60000})
				.should('contain', REFRESHED_FORM.title);
		});
	});

	it('places a form of the Forms list on a page through a reference, and its submissions reach Results', () => {
		const formPath = `${FORMS_PATH}/${REFERENCED_FORM.name}`;
		let formId = '';
		createFormNode(REFERENCED_FORM.name, REFERENCED_FORM.title, [getInputTextNode({name: 'fullName', title: 'Full name'})], {
			actions: [getSaveToJcrActionNode()]
		}).then((response: {data?: {jcr?: {addNode?: {uuid?: string}}}}) => {
			formId = response?.data?.jcr?.addNode?.uuid ?? '';
			expect(formId, 'the uuid of the form').not.to.be.empty;
		});
		publishAndWaitJobEnding(formPath);

		// The editor drops a form reference in the area of the page, in the Page Builder.
		const jcontent = JContent.visit(SITE, 'en', `pages/home/${PAGE.name}`);
		inPageBuilder(`[jahiatype="module"][path="${AREA_PATH}"] [jahiatype="module"][type="placeholder"]`)
			.first()
			.invoke('attr', 'id')
			.then(placeholderId => inPageBuilder(`[jahiatype="createbuttons"][data-jahia-id="${placeholderId}"] [data-sel-role="createContent"]`).first().click());
		jcontent.getCreateContent().getContentTypeSelector()
			.searchForContentType('fmdb:formReference')
			.selectContentType('fmdb:formReference')
			.create();

		// The picker of the reference opens on the Forms of the accordion, first.
		const contentEditor = new ContentEditor();
		const formField = contentEditor.getPickerField('fmdb:formReference_j:node', false);
		const picker = formField.open();
		picker.get().find('section.moonstone-accordionItem header[aria-controls]').first()
			.should('have.attr', 'aria-controls', 'picker-formidable-forms');
		picker.getTable().getRowByLabel(REFERENCED_FORM.title).click();
		picker.select();
		formField.assertValue(REFERENCED_FORM.title);
		contentEditor.create();
		cy.then(() => referencedFormsIn(AREA_PATH).should('include', formId));

		// Published, the page renders the form, and a visitor's submission lands in Results.
		publishAndWaitJobEnding(PAGE_PATH);
		const form = visitLiveForm(`home/${PAGE.name}.html`);
		form.getTextInput('fullName').type('Accordion Visitor').shouldBeValid();
		form.submit();
		form.waitForSubmit().shouldHaveSubmissionMessage('Form submitted successfully!');
		getLatestLiveFormSubmission(REFERENCED_FORM.name).its('path').should('contain', `/formidable-results/${REFERENCED_FORM.name}/`);

		cy.visit(RESULTS_PAGE);
		cy.get(`[data-sel-role="form-results-entry"][data-sel-name="${REFERENCED_FORM.name}"]`, {timeout: 60000})
			.should('contain', REFERENCED_FORM.title);
	});

	// A fresh instance refuses fmdb:form in a page area (see above): the pre-change state needs an upgrade test.
	it.skip('keeps a form dropped on a page before the change rendering and receiving submissions', () => {});
});
