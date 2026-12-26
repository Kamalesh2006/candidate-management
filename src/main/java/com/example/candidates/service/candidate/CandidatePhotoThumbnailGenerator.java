package com.example.candidates.service.candidate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Optional;

/**
 * Generates compact JPEG thumbnails from validated original photo bytes.
 * Intended strictly for asynchronous Kafka consumer execution (never called on the upload request path).
 * Checks image dimensions before decoding to defend against decompression bombs.
 */
@Component
public class CandidatePhotoThumbnailGenerator {

    private static final Logger log = LoggerFactory.getLogger(CandidatePhotoThumbnailGenerator.class);
    static final String THUMBNAIL_CONTENT_TYPE = "image/jpeg";

    private final int maxDimension;
    private final int maxSourceDimension;
    private final float jpegQuality;

    public CandidatePhotoThumbnailGenerator(
            @Value("${app.photo.thumbnail.max-dimension:128}") int maxDimension,
            @Value("${app.photo.thumbnail.max-source-dimension:4096}") int maxSourceDimension,
            @Value("${app.photo.thumbnail.jpeg-quality:0.82}") float jpegQuality
    ) {
        this.maxDimension = maxDimension;
        this.maxSourceDimension = maxSourceDimension;
        this.jpegQuality = Math.max(0.1f, Math.min(1.0f, jpegQuality));
    }

    /**
     * Returns compressed JPEG thumbnail bytes, or empty if the format has no built-in JDK decoder
     * (e.g., WebP without an ImageIO plugin) or exceeds safe dimension bounds.
     */
    public Optional<byte[]> generate(byte[] sourceBytes, String sourceContentType) {
        if (sourceBytes == null || sourceBytes.length == 0) {
            return Optional.empty();
        }
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(sourceBytes))) {
            if (iis == null) {
                return Optional.empty();
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                log.warn("PHOTO_THUMBNAIL_SKIPPED reason=unsupported_decoder contentType={}", sourceContentType);
                return Optional.empty();
            }

            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > maxSourceDimension || height > maxSourceDimension) {
                    log.warn("PHOTO_THUMBNAIL_SKIPPED reason=invalid_dimensions width={} height={} max={}",
                            width, height, maxSourceDimension);
                    return Optional.empty();
                }

                BufferedImage source = reader.read(0);
                if (source == null) {
                    return Optional.empty();
                }
                BufferedImage scaled = scaleToFit(source, maxDimension);
                return Optional.of(encodeJpeg(scaled));
            } finally {
                reader.dispose();
            }
        } catch (IOException ex) {
            log.warn("PHOTO_THUMBNAIL_FAILED contentType={} reason={}", sourceContentType, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private BufferedImage scaleToFit(BufferedImage source, int maxSide) {
        int srcW = source.getWidth();
        int srcH = source.getHeight();
        double scale = Math.min(1.0, (double) maxSide / Math.max(srcW, srcH));
        int dstW = Math.max(1, (int) Math.round(srcW * scale));
        int dstH = Math.max(1, (int) Math.round(srcH * scale));

        // Flatten alpha channel onto white because JPEG does not support transparency.
        BufferedImage canvas = new BufferedImage(dstW, dstH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, dstW, dstH);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(source, 0, 0, dstW, dstH, null);
        } finally {
            g.dispose();
        }
        return canvas;
    }

    private byte[] encodeJpeg(BufferedImage image) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            throw new IOException("No JPEG ImageWriter available");
        }
        ImageWriter writer = writers.next();
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ImageOutputStream ios = ImageIO.createImageOutputStream(baos)) {
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(jpegQuality);
            }
            writer.write(null, new IIOImage(image, null, null), param);
            ios.flush();
            return baos.toByteArray();
        } finally {
            writer.dispose();
        }
    }
}
