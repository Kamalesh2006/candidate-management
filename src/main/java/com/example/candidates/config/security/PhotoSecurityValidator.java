package com.example.candidates.config.security;

import com.example.candidates.exception.domain.InvalidRequestException;
import com.example.candidates.exception.domain.RequestValidationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Deep security and structural integrity validator for uploaded candidate profile photos.
 * Defends against:
 * <ul>
 *   <li>Oversized / chunked memory-exhaustion uploads (413)</li>
 *   <li>Path traversal, control chars, disallowed and double extensions in filenames (400)</li>
 *   <li>Magic-byte spoofing, Content-Type/extension mismatches, and non-image uploads (400)</li>
 *   <li>Truncated/corrupted images via full ImageIO decode and container checks (400)</li>
 *   <li>Decompression bombs / pixel floods via pre-decode dimension &amp; pixel caps (400)</li>
 *   <li>Appended polyglot payloads (PNG IEND, JPEG EOI, WebP RIFF size) and embedded script markers (400)</li>
 * </ul>
 */
@Component
public class PhotoSecurityValidator {

    public record ValidatedPhoto(byte[] bytes, String contentType) {
    }

    private static final byte[] PNG_SIGNATURE = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };
    private static final byte[] PNG_IEND_TRAILER = new byte[]{
            0x00, 0x00, 0x00, 0x00, 'I', 'E', 'N', 'D', (byte) 0xAE, 0x42, 0x60, (byte) 0x82
    };
    private static final byte[] RIFF_SIGNATURE = new byte[]{'R', 'I', 'F', 'F'};
    private static final byte[] WEBP_SIGNATURE = new byte[]{'W', 'E', 'B', 'P'};
    private static final Set<String> WEBP_CHUNKS = Set.of("VP8 ", "VP8L", "VP8X");

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp");
    private static final Set<String> DANGEROUS_EXTENSIONS = Set.of(
            "php", "phtml", "jsp", "jspx", "asp", "aspx", "exe", "sh", "bat", "cmd",
            "js", "mjs", "cjs", "ts", "html", "htm", "xhtml", "svg", "svgz", "xml",
            "jar", "war", "py", "rb", "pl", "cgi"
    );
    private static final Map<String, Set<String>> EXTENSION_TO_MIME = Map.of(
            "jpg", Set.of("image/jpeg"),
            "jpeg", Set.of("image/jpeg"),
            "png", Set.of("image/png"),
            "webp", Set.of("image/webp")
    );
    private static final Set<String> FORBIDDEN_ACTIVE_MARKERS = Set.of(
            "<script", "</script", "<svg", "<!doctype html", "<html", "javascript:", "<?php", "<iframe", "onerror=", "onload="
    );

    private final long maxPhotoBytes;
    private final int maxSourceDimension;
    private final long maxPixels;

    public PhotoSecurityValidator(
            @Value("${app.photo.max-bytes:2097152}") long maxPhotoBytes,
            @Value("${app.photo.thumbnail.max-source-dimension:4096}") int maxSourceDimension
    ) {
        this.maxPhotoBytes = maxPhotoBytes;
        this.maxSourceDimension = maxSourceDimension;
        this.maxPixels = (long) maxSourceDimension * maxSourceDimension;
    }

    public ValidatedPhoto validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new InvalidRequestException("Profile photo file is required.");
        }
        if (file.getSize() > maxPhotoBytes) {
            throw payloadTooLarge();
        }

        String extension = validateFilenameAndExtractExtension(file.getOriginalFilename());
        byte[] bytes = readBounded(file);
        String verifiedContentType = detectAllowedImageType(bytes);
        if (verifiedContentType == null) {
            throw new InvalidRequestException("Only valid JPEG, PNG, or WebP images are allowed.");
        }

        validateDeclaredContentType(file.getContentType(), verifiedContentType);
        if (extension != null && !EXTENSION_TO_MIME.getOrDefault(extension, Set.of()).contains(verifiedContentType)) {
            throw new InvalidRequestException("File extension '." + extension + "' does not match the actual image format.");
        }

        rejectActiveContentMarkers(bytes);
        validateContainerIntegrity(bytes, verifiedContentType);
        decodeAndCheckDimensions(bytes, verifiedContentType);

        return new ValidatedPhoto(bytes, verifiedContentType);
    }

    private String validateFilenameAndExtractExtension(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            return null;
        }
        for (int i = 0; i < originalFilename.length(); i++) {
            char ch = originalFilename.charAt(i);
            if (ch == '\0' || ch == '\r' || ch == '\n' || ch == '/' || ch == '\\') {
                throw new InvalidRequestException("Invalid characters in uploaded photo filename.");
            }
        }
        if (originalFilename.contains("..")) {
            throw new InvalidRequestException("Invalid path sequence in uploaded photo filename.");
        }
        String lower = originalFilename.trim().toLowerCase(Locale.ROOT);
        int lastDot = lower.lastIndexOf('.');
        if (lastDot < 0) {
            return null;
        }
        String[] segments = lower.split("\\.");
        // Guard against double-extension tricks like "avatar.php.jpg" or "xss.svg.png".
        for (int i = 1; i < segments.length; i++) {
            if (DANGEROUS_EXTENSIONS.contains(segments[i])) {
                throw new InvalidRequestException("Uploaded photo filename contains a disallowed extension.");
            }
        }
        String ext = lower.substring(lastDot + 1);
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new InvalidRequestException("Only .jpg, .jpeg, .png, or .webp photo files are allowed.");
        }
        return ext;
    }

    private void validateDeclaredContentType(String rawContentType, String verifiedContentType) {
        if (rawContentType == null || rawContentType.isBlank()) {
            return;
        }
        String normalized = rawContentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
        if ("application/octet-stream".equals(normalized)) {
            return;
        }
        if ("image/jpg".equals(normalized)) {
            normalized = "image/jpeg";
        }
        if (!normalized.equals(verifiedContentType)) {
            throw new InvalidRequestException(
                    "Declared Content-Type '" + normalized + "' does not match the actual image format."
            );
        }
    }

    private void rejectActiveContentMarkers(byte[] bytes) {
        // ASCII / ISO-8859-1 preserves every byte 1:1 for case-insensitive signature scanning.
        String lowerAscii = new String(bytes, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
        for (String marker : FORBIDDEN_ACTIVE_MARKERS) {
            if (lowerAscii.contains(marker)) {
                throw new InvalidRequestException("Uploaded image contains disallowed embedded script or markup content.");
            }
        }
    }

    private void validateContainerIntegrity(byte[] bytes, String contentType) {
        switch (contentType) {
            case "image/png" -> validatePngTrailer(bytes);
            case "image/jpeg" -> validateJpegTrailer(bytes);
            case "image/webp" -> validateWebpContainer(bytes);
            default -> throw new InvalidRequestException("Unsupported image format.");
        }
    }

    private void validatePngTrailer(byte[] bytes) {
        if (bytes.length < PNG_SIGNATURE.length + PNG_IEND_TRAILER.length) {
            throw new InvalidRequestException("Uploaded PNG image is corrupted or truncated.");
        }
        int start = bytes.length - PNG_IEND_TRAILER.length;
        if (!Arrays.equals(bytes, start, bytes.length, PNG_IEND_TRAILER, 0, PNG_IEND_TRAILER.length)) {
            throw new InvalidRequestException("Uploaded PNG image is corrupted or contains trailing data.");
        }
    }

    private void validateJpegTrailer(byte[] bytes) {
        if (bytes.length < 4) {
            throw new InvalidRequestException("Uploaded JPEG image is corrupted or truncated.");
        }
        int end = bytes.length - 1;
        while (end > 1 && (bytes[end] == 0x00 || bytes[end] == '\n' || bytes[end] == '\r' || bytes[end] == ' ')) {
            end--;
        }
        if ((bytes[end - 1] & 0xFF) != 0xFF || (bytes[end] & 0xFF) != 0xD9) {
            throw new InvalidRequestException("Uploaded JPEG image is corrupted or contains trailing data.");
        }
    }

    private void validateWebpContainer(byte[] bytes) {
        if (bytes.length < 16) {
            throw new InvalidRequestException("Uploaded WebP image is corrupted or truncated.");
        }
        long riffSize = Integer.toUnsignedLong(ByteBuffer.wrap(bytes, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());
        long expectedTotal = riffSize + 8L;
        if (expectedTotal != bytes.length && expectedTotal + 1L != bytes.length) {
            throw new InvalidRequestException("Uploaded WebP image is corrupted or contains trailing data.");
        }
        String chunkType = new String(bytes, 12, 4, StandardCharsets.US_ASCII);
        if (!WEBP_CHUNKS.contains(chunkType)) {
            throw new InvalidRequestException("Uploaded WebP image has an invalid or unsupported chunk header.");
        }
    }

    private void decodeAndCheckDimensions(byte[] bytes, String contentType) {
        if ("image/webp".equals(contentType)) {
            // JDK ImageIO has no default WebP decoder; structural RIFF verification ran above.
            return;
        }
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (iis == null) {
                throw new InvalidRequestException("Uploaded profile photo is corrupted or unreadable.");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new InvalidRequestException("Uploaded profile photo could not be decoded.");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0) {
                    throw new InvalidRequestException("Uploaded profile photo has invalid image dimensions.");
                }
                if (width > maxSourceDimension || height > maxSourceDimension
                        || (long) width * height > maxPixels) {
                    throw new InvalidRequestException(
                            "Uploaded profile photo dimensions exceed the maximum allowed limit of "
                                    + maxSourceDimension + "×" + maxSourceDimension + " px."
                    );
                }
                BufferedImage decoded = reader.read(0);
                if (decoded == null) {
                    throw new InvalidRequestException("Uploaded profile photo is corrupted or unreadable.");
                }
            } finally {
                reader.dispose();
            }
        } catch (InvalidRequestException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw new InvalidRequestException("Uploaded profile photo is corrupted or invalid.");
        }
    }

    private byte[] readBounded(MultipartFile file) {
        int limit = Math.toIntExact(maxPhotoBytes);
        try (InputStream in = file.getInputStream()) {
            byte[] data = in.readNBytes(limit + 1);
            if (data.length > limit) {
                throw payloadTooLarge();
            }
            if (data.length == 0) {
                throw new InvalidRequestException("Profile photo file is required.");
            }
            return data;
        } catch (IOException ex) {
            throw new InvalidRequestException("Unable to read uploaded profile photo.");
        }
    }

    private RequestValidationException payloadTooLarge() {
        return new RequestValidationException(
                HttpStatus.PAYLOAD_TOO_LARGE,
                "Payload Too Large",
                "Profile photo exceeds the maximum allowed size of " + maxPhotoBytes + " bytes (" + formatLimitMb() + ")."
        );
    }

    private String formatLimitMb() {
        double mb = maxPhotoBytes / (1024.0 * 1024.0);
        return (mb == Math.rint(mb) ? String.valueOf((long) mb) : String.format(Locale.ROOT, "%.1f", mb)) + " MB";
    }

    public static String detectAllowedImageType(byte[] bytes) {
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (bytes.length >= PNG_SIGNATURE.length
                && Arrays.equals(bytes, 0, PNG_SIGNATURE.length, PNG_SIGNATURE, 0, PNG_SIGNATURE.length)) {
            return "image/png";
        }
        if (bytes.length >= 12
                && Arrays.equals(bytes, 0, 4, RIFF_SIGNATURE, 0, 4)
                && Arrays.equals(bytes, 8, 12, WEBP_SIGNATURE, 0, 4)) {
            return "image/webp";
        }
        return null;
    }
}
