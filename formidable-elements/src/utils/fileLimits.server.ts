import {server} from "@jahia/javascript-modules-library";

/**
 * The effective upload limits of a file field, from the engine's UploadLimitsService: the lower of the field's settings
 * and the server's, computed on the server in one place. The browser checks them, and the server checks them again.
 */
export interface FileLimits {
	/** The size of one file, in bytes. Undefined: the engine could not tell, the browser checks no size. */
	maxFileSizeBytes?: number;
	/** The number of files in the field. Undefined: the engine could not tell, the browser checks no count. */
	maxFiles?: number;
}

const UPLOAD_LIMITS_SERVICE = "org.jahia.modules.formidable.engine.files.UploadLimitsService";

// The engine's service, reached over OSGi. The field goes as its node, which the service reads its limits from.
interface UploadLimitsServiceLike {
	maxFileSizeBytes(field: unknown): number;
	maxFiles(field: unknown): number;
}

/**
 * The effective upload limits of a file field. Without the engine's service — not deployed, or failing — the field
 * checks no limit in the browser: the server checks every file anyway.
 *
 * @param field the file field's node — the engine reads its limits from it
 */
export const fileLimitsOf = (field: unknown): FileLimits => {
	try {
		const service = server.osgi.getService(UPLOAD_LIMITS_SERVICE) as UploadLimitsServiceLike | null;
		if (!service) {
			return {};
		}
		return {
			maxFileSizeBytes: Number(service.maxFileSizeBytes(field)),
			maxFiles: Number(service.maxFiles(field))
		};
	} catch (error) {
		console.error("[Formidable] Could not read the upload limits of a file field", error);
		return {};
	}
};
