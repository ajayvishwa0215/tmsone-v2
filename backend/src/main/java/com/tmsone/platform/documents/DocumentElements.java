package com.tmsone.platform.documents;

import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class DocumentElements {
    private static final Set<String> FONTS = Set.of("SANS", "SERIF", "MONO");

    private DocumentElements() { }

    record Settings(String fontFamily, String linkUrl, String tableSection, List<String> tableFields) { }

    static Settings validate(String kind, String link, String font, String section,
            List<String> columns, List<TmsOnePdf.BodySection> catalog) {
        if (font != null && !FONTS.contains(font)) throw invalid("Select an available font");
        if ("LINK".equals(kind)) return new Settings(font, safeLink(link), null, null);
        if (!"TABLE".equals(kind)) return new Settings(font, null, null, null);

        var table = catalog.stream()
            .filter(item -> item.key().equals(section) && "TABLE".equals(item.kind()))
            .findFirst().orElseThrow(() -> invalid("Select a related records table for this document type"));
        if (columns == null) return new Settings(font, null, section, null);
        var seen = new HashSet<String>();
        for (String key : columns) {
            if (key == null || !seen.add(key) || table.fields().stream().noneMatch(item -> item.key().equals(key))) {
                throw invalid("Choose distinct columns from the related records table");
            }
        }
        if (columns.isEmpty()) throw invalid("Select at least one column for the related records table");
        return new Settings(font, null, section, List.copyOf(columns));
    }

    private static String safeLink(String value) {
        if (value == null || value.isBlank() || value.length() > 1000) {
            throw invalid("Enter an HTTPS or HTTP link of up to 1000 characters");
        }
        URI uri;
        try {
            uri = URI.create(value.strip());
        } catch (IllegalArgumentException error) {
            throw invalid("Enter a valid HTTPS or HTTP link");
        }
        if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getRawUserInfo() != null) {
            throw invalid("Enter a web link without user credentials");
        }
        return uri.toASCIIString();
    }

    static String render(DocumentLayout.Block block, boolean rtl, Map<String,Object> values, String label,
            Function<DocumentLayout.Block,String> tables) {
        return switch (block.kind()) {
            case "LINE" -> "<div style=\"border-top:1pt solid #526580; min-height:2pt\"></div>";
            case "BOX" -> "<div style=\"border:1pt solid #7b8aa3; padding:6pt; min-height:14pt\">"
                + (label == null ? "" : "<p class=\"rw-layout-value\">" + TmsOnePdf.escape(label) + "</p>") + "</div>";
            case "LINK" -> "<p class=\"rw-layout-value\"><a style=\"color:#15549c;text-decoration:underline\" href=\""
                + TmsOnePdf.escape(block.linkUrl()) + "\">"
                + TmsOnePdf.escape(label == null ? block.linkUrl() : label) + "</a></p>";
            case "SIGNATURE" -> {
                Object signer = block.field() == null ? null : values.get(block.field());
                String caption = label == null ? rtl ? "التوقيع" : "Signature" : label;
                yield "<div style=\"padding-top:21pt\"><p class=\"rw-layout-value\" style=\"border-top:1pt solid #526580;padding-top:3pt\">"
                    + TmsOnePdf.escape(caption) + "</p>" + (signer == null ? "" : "<p class=\"rw-layout-value\">"
                    + TmsOnePdf.escape(signer) + "</p>") + "</div>";
            }
            case "TABLE" -> tables.apply(block);
            default -> throw new IllegalArgumentException("Unsupported document element");
        };
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
