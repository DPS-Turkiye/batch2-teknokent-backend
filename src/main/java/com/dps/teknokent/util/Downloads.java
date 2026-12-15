package com.dps.teknokent.util;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** A file the backend hands out for saving, or a public image it shows. */
public final class Downloads {

	private static final Set<String> PUBLIC_IMAGE_TYPES = Set.of("image/png", "image/jpeg", "image/webp");

	private Downloads() {
	}

	/**
	 * An image anybody may load, such as an institution's logo in a mail or on a program page: shown inline, cached a
	 * day (its address changes when the image does) under {@code version} as its ETag, and with nosniff and a sandbox
	 * so it can only ever be an image. A type other than PNG, JPEG or WebP is sent as plain bytes, which no browser
	 * shows.
	 */
	public static ResponseEntity<byte[]> publicImage(byte[] body, String contentType, String version) {
		MediaType type = PUBLIC_IMAGE_TYPES.contains(contentType) ? MediaType.parseMediaType(contentType)
				: MediaType.APPLICATION_OCTET_STREAM;
		return ResponseEntity.ok()
				.contentType(type)
				.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().build().toString())
				.header("X-Content-Type-Options", "nosniff")
				.header("Content-Security-Policy", "default-src 'none'; sandbox")
				.header("Cross-Origin-Resource-Policy", "cross-origin")
				.cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic())
				.eTag(version)
				.body(body);
	}

	/**
	 * Always an attachment with nosniff, so an uploaded file is never rendered in the app's origin, and never cached,
	 * since every download is personal. The name is sent UTF-8 encoded: program and file names are often Turkish.
	 */
	public static ResponseEntity<byte[]> attachment(byte[] body, String filename, String contentType) {
		return ResponseEntity.ok()
				.contentType(mediaType(contentType))
				.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
						.filename(filename, StandardCharsets.UTF_8)
						.build()
						.toString())
				.header("X-Content-Type-Options", "nosniff")
				.cacheControl(CacheControl.noStore().cachePrivate())
				.body(body);
	}

	// An uploaded file's type comes from the uploader's browser; a malformed one must not turn the download into a 500.
	private static MediaType mediaType(String contentType) {
		if (contentType == null || contentType.isBlank()) {
			return MediaType.APPLICATION_OCTET_STREAM;
		}
		try {
			return MediaType.parseMediaType(contentType);
		} catch (InvalidMediaTypeException malformed) {
			return MediaType.APPLICATION_OCTET_STREAM;
		}
	}
}
