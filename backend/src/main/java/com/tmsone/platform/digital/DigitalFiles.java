package com.tmsone.platform.digital;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

public final class DigitalFiles {
    private DigitalFiles() { }

    public static FileData read(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > 8_388_608) {
            throw invalid("Select a PDF, JPEG or PNG file up to 8 MB");
        }
        byte[] payload;
        try {
            payload = file.getBytes();
        } catch (IOException failure) {
            throw invalid("Could not read the uploaded file");
        }
        String media;
        if (starts(payload,0x25,0x50,0x44,0x46,0x2d)) media = "application/pdf";
        else if (starts(payload,0x89,0x50,0x4e,0x47,0x0d,0x0a,0x1a,0x0a)) media = "image/png";
        else if (starts(payload,0xff,0xd8,0xff)) media = "image/jpeg";
        else throw invalid("The file does not contain a supported PDF, JPEG or PNG");
        String filename = Optional.ofNullable(file.getOriginalFilename()).orElse("").replace('\\','/');
        filename = filename.substring(filename.lastIndexOf('/')+1).replaceAll("[\\p{Cntrl}\\p{Cf}]", "").strip();
        if (filename.isEmpty()) filename = switch (media) {
            case "application/pdf" -> "document.pdf";
            case "image/png" -> "document.png";
            default -> "document.jpg";
        };
        int end = filename.offsetByCodePoints(0,Math.min(160,filename.codePointCount(0,filename.length())));
        return new FileData(filename.substring(0,end),media,payload);
    }

    public static ResponseEntity<byte[]> download(FileData file) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.contentType()))
            .contentLength(file.bytes().length).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(file.filename(),StandardCharsets.UTF_8).build().toString())
            .header("X-Content-Type-Options","nosniff").body(file.bytes());
    }

    private static boolean starts(byte[] bytes, int... signature) {
        if (bytes.length < signature.length) return false;
        for (int n = 0; n < signature.length; n++) if ((bytes[n] & 0xff) != signature[n]) return false;
        return true;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);
    }

    public record FileData(String filename,String contentType,byte[] bytes) { }
}
