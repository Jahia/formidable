/** The effective upload limits of a file field, computed by the engine: the lower of the field's settings and the server's. */
export interface FileLimits {
	/** In bytes. Absent when the engine could not tell. */
	maxFileSizeBytes?: number;
	/** Absent when the engine could not tell. */
	maxFiles?: number;
}

export const UPLOAD_LIMITS_SERVICE = "org.jahia.modules.formidable.engine.files.UploadLimitsService";

export interface UploadLimitsServiceLike {
	maxFileSizeBytes(field: unknown): number;
	maxFiles(field: unknown): number;
}

const pathOf = (field: unknown): string => {
	try {
		return String((field as {getPath: () => string}).getPath());
	} catch {
		return "(unknown path)";
	}
};

/**
 * @param getService the modules library's `server.osgi.getService`, passed in so that this module stays free of it
 */
export const fileLimitsOf = (field: unknown, getService: (name: string) => unknown): FileLimits => {
	try {
		const service = getService(UPLOAD_LIMITS_SERVICE) as UploadLimitsServiceLike | null | undefined;
		if (!service) {
			console.warn(`[Formidable] The engine's UploadLimitsService is not available: the file field ${pathOf(field)} gets no limits`);
			return {};
		}
		return {
			maxFileSizeBytes: Number(service.maxFileSizeBytes(field)),
			maxFiles: Number(service.maxFiles(field))
		};
	} catch (error) {
		console.error(`[Formidable] Could not read the upload limits of the file field ${pathOf(field)}`, error);
		return {};
	}
};
