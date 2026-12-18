package com.tmsone.platform.files;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

public final class ImageUpload {
    private static final int MAX_SIDE = 4096;

    private ImageUpload() {}

    public static Image read(MultipartFile file, int maxBytes) {
        if (file == null || file.isEmpty()) throw invalid("Choose a PNG, JPEG or WebP image");
        if (file.getSize() > maxBytes) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "The image exceeds the upload size limit");
        }
        try {
            byte[] bytes = file.getBytes();
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw invalid("Choose a valid PNG, JPEG or WebP image");
                var reader = readers.next();
                try {
                    var format = Format.from(reader.getFormatName());
                    reader.setInput(input, true, true);
                    int width = reader.getWidth(0);
                    int height = reader.getHeight(0);
                    if (width < 1 || height < 1 || width > MAX_SIDE || height > MAX_SIDE) {
                        throw invalid("Image width and height must be between 1 and 4096 pixels");
                    }
                    var decoded = reader.read(0);
                    if (decoded == null || decoded.getWidth() != width || decoded.getHeight() != height) {
                        throw invalid("The image could not be decoded");
                    }
                    return new Image(bytes, format.contentType, safeName(file.getOriginalFilename(), format), width, height);
                } finally {
                    reader.dispose();
                }
            }
        } catch (ResponseStatusException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw invalid("The image could not be decoded");
        }
    }

    public static ResponseEntity<byte[]> response(Image image) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.contentType()))
            .contentLength(image.bytes().length).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.inline().filename(image.filename(), StandardCharsets.UTF_8).build().toString())
            .header("X-Content-Type-Options", "nosniff")
            .header("Cross-Origin-Resource-Policy", "same-origin")
            .body(image.bytes());
    }

    private static String safeName(String original, Format format) {
        String path = Optional.ofNullable(original).orElse("").replace('\\', '/');
        String leaf = path.substring(path.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\\p{Cf}]", "").strip();
        int suffix = leaf.lastIndexOf('.');
        String stem = (suffix < 0 ? leaf : leaf.substring(0, suffix)).strip();
        if (stem.isEmpty()) stem = "image";
        int end = stem.offsetByCodePoints(0, Math.min(150, stem.codePointCount(0, stem.length())));
        return stem.substring(0, end) + format.extension;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private enum Format {
        PNG("image/png", ".png"), JPEG("image/jpeg", ".jpg"), WEBP("image/webp", ".webp");

        final String contentType;
        final String extension;

        Format(String contentType, String extension) {
            this.contentType = contentType;
            this.extension = extension;
        }

        static Format from(String format) {
            return switch (format.toLowerCase(Locale.ROOT)) {
                case "png" -> PNG;
                case "jpeg", "jpg" -> JPEG;
                case "webp" -> WEBP;
                default -> throw invalid("Choose a valid PNG, JPEG or WebP image");
            };
        }
    }

    public record Image(byte[] bytes, String contentType, String filename, int width, int height) {}
}
