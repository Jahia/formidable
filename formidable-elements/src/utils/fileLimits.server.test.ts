import {afterEach, describe, expect, it, vi} from 'vitest';
import {fileLimitsOf, UPLOAD_LIMITS_SERVICE, type UploadLimitsServiceLike} from './fileLimits.server';

const FIELD_PATH = '/sites/acme/contents/form/fields/attachments';
const field = {getPath: () => FIELD_PATH};

describe('fileLimitsOf', () => {
	afterEach(() => {
		vi.restoreAllMocks();
	});

	it('hands the island the limits the engine computes for the field', () => {
		const service: UploadLimitsServiceLike = {
			maxFileSizeBytes: vi.fn(() => 2_621_440),
			maxFiles: vi.fn(() => 3)
		};
		const getService = vi.fn(() => service);

		expect(fileLimitsOf(field, getService)).toEqual({maxFileSizeBytes: 2_621_440, maxFiles: 3});
		expect(getService).toHaveBeenCalledWith(UPLOAD_LIMITS_SERVICE);
		expect(service.maxFileSizeBytes).toHaveBeenCalledWith(field);
		expect(service.maxFiles).toHaveBeenCalledWith(field);
	});

	it('hands no limits without the engine, and says so', () => {
		const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);

		expect(fileLimitsOf(field, () => null)).toEqual({});
		expect(warn).toHaveBeenCalledOnce();
		expect(warn.mock.calls[0][0]).toContain(FIELD_PATH);
	});

	it('hands no limits when the engine fails, and logs the error', () => {
		const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
		const failing: UploadLimitsServiceLike = {
			maxFileSizeBytes: () => {
				throw new Error('repository down');
			},
			maxFiles: () => 1
		};

		expect(fileLimitsOf(field, () => failing)).toEqual({});
		expect(error).toHaveBeenCalledOnce();
		expect(error.mock.calls[0][0]).toContain(FIELD_PATH);
	});
});
