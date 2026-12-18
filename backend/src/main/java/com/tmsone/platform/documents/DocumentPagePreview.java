package com.tmsone.platform.documents;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

final class DocumentPagePreview {
    private DocumentPagePreview() { }

    static ResponseEntity<byte[]> render(byte[] pdf, int requestedPage) {
        try (var document = Loader.loadPDF(pdf); var output = new ByteArrayOutputStream()) {
            int pages = document.getNumberOfPages();
            int page = Math.clamp(requestedPage, 1, pages);
            var renderer = new PDFRenderer(document);
            renderer.setSubsamplingAllowed(true);
            var image = renderer.renderImageWithDPI(page - 1, 112, ImageType.RGB);
            ImageIO.write(image, "png", output);
            return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noStore())
                .header("X-TmsOne-Preview-Page", Integer.toString(page))
                .header("X-TmsOne-Preview-Pages", Integer.toString(pages))
                .body(output.toByteArray());
        } catch (IOException error) {
            throw new IllegalStateException("Could not generate document page preview", error);
        }
    }
}
