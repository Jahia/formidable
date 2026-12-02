import {gql} from '@apollo/client';

/** The forms of the folder, in edit. The folder does not exist before the first form: the list is then empty. */
export const GET_FORMS = gql`
    query FormidableForms($path: String!, $language: String!) {
        jcr(workspace: EDIT) {
            nodeByPath(path: $path) {
                uuid
                workspace
                children(typesFilter: {types: ["fmdbmix:formRoot"]}) {
                    nodes {
                        uuid
                        workspace
                        path
                        name
                        displayName(language: $language)
                        lastModified: property(name: "jcr:lastModified") {
                            value
                        }
                        lastModifiedBy: property(name: "jcr:lastModifiedBy") {
                            value
                        }
                        aggregatedPublicationInfo(language: $language) {
                            publicationStatus
                        }
                    }
                }
            }
        }
    }
`;

/** The folders under the site node, to create what is missing before the first form. */
export const GET_FOLDERS = gql`
    query FormidableFolders($site: String!) {
        jcr(workspace: EDIT) {
            nodeByPath(path: $site) {
                uuid
                workspace
                formidable: children(names: ["formidable"]) {
                    nodes {
                        uuid
                        workspace
                        forms: children(names: ["forms"]) {
                            nodes {
                                uuid
                                workspace
                            }
                        }
                    }
                }
            }
        }
    }
`;

export const CREATE_FORMIDABLE_FOLDER = gql`
    mutation CreateFormidableFolder($site: String!) {
        jcr {
            mutateNode(pathOrId: $site) {
                addChild(name: "formidable", primaryNodeType: "fmdb:formidableFolder") {
                    addChild(name: "forms", primaryNodeType: "fmdb:formsFolder") {
                        uuid
                    }
                }
            }
        }
    }
`;

export const CREATE_FORMS_FOLDER = gql`
    mutation CreateFormsFolder($formidable: String!) {
        jcr {
            mutateNode(pathOrId: $formidable) {
                addChild(name: "forms", primaryNodeType: "fmdb:formsFolder") {
                    uuid
                }
            }
        }
    }
`;

export interface FormRow {
    uuid: string;
    path: string;
    name: string;
    displayName?: string;
    lastModified?: {value?: string};
    lastModifiedBy?: {value?: string};
    aggregatedPublicationInfo?: {publicationStatus?: string};
}

export interface FormsData {
    jcr?: {nodeByPath?: {children?: {nodes?: FormRow[]}}};
}

export interface FoldersData {
    jcr?: {nodeByPath?: {formidable?: {nodes?: Array<{forms?: {nodes?: unknown[]}}>}}};
}
