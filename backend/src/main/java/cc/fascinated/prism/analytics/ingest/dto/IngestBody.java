package cc.fascinated.prism.analytics.ingest.dto;

import cc.fascinated.prism.common.exception.ApiException;

/**
 * A request body read off the wire, with the reason it could not be read when that happened. The failure is held
 * back until the caller's key has been checked, so an unauthenticated caller learns nothing about the body.
 *
 * @param bytes the decompressed body, empty when it could not be read
 * @param failure the reason the body could not be read, or {@code null}
 */
public record IngestBody(byte[] bytes, ApiException failure) {
}
