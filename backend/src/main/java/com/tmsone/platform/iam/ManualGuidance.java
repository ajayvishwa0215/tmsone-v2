package com.tmsone.platform.iam;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.util.HtmlUtils;

/** Selects a procedure. Only the caller's filtered manual supplies answer text. */
final class ManualGuidance {
    record Task(String chapter, int section, boolean paragraph, int first, int last, String permission, Pattern terms) {}
    record Guide(String chapter, String title, String heading, List<String> steps) {}
    private static final Pattern ITEMS = Pattern.compile("(?s)<li>(.*?)</li>");
    private static final Pattern PARAGRAPHS = Pattern.compile("(?s)<p(?: [^>]*)?>(.*?)</p>");
    private final List<Task> rules;

    ManualGuidance(Map<String,List<ManualController.Chapter>> editions) throws IOException {
        var source = new ClassPathResource("manual/tasks.txt").getContentAsString(StandardCharsets.UTF_8);
        rules = source.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).map(line -> {
            var fields = line.split(" ", 3);
            var target = fields[0].split(":");
            boolean paragraph = target.length == 3 && target[2].startsWith("p");
            var range = target.length == 3 ? target[2].replaceFirst("^p","").split("-") : new String[]{"1","20"};
            int section = Integer.parseInt(target[1]);
            var match = Pattern.compile("(?<![\\p{L}\\p{N}])(?:ال)?(?:" + fields[2] + ")(?:s|es|er|ing|ation|ات)?(?![\\p{L}\\p{N}])");
            return new Task(target[0],section,paragraph,Integer.parseInt(range[0]),Integer.parseInt(range[range.length-1]),fields[1],match);
        }).toList();
        // Catch manual edits that would silently invalidate a localized procedure.
        editions.forEach((locale, chapters) -> {
            for (var rule : rules) {
                var chapter = chapters.stream().filter(c -> c.id().equals(rule.chapter)).findFirst().orElseThrow();
                if (extract(rule, chapter.title(), chapter.body()) == null)
                    throw new IllegalStateException(locale + "/" + rule.chapter + " section " + rule.section);
            }
        });
    }

    static String plain(String html) {
        return HtmlUtils.htmlUnescape(html.replaceAll("<[^>]+>", "")).replaceAll("\\s+", " ").strip();
    }

    Task resolve(String query) {
        for (var rule : rules) if (rule.terms.matcher(query).find()) return rule;
        return null;
    }

    Guide extract(Task task, String title, String filtered) {
        var sections = filtered.split("<h3>");
        if (task.section >= sections.length) return null;
        String body = sections[task.section];
        String heading = task.section == 0 ? "" : plain(body.split("</h3>",2)[0]);
        var steps = (task.paragraph ? PARAGRAPHS : ITEMS).matcher(body).results().map(m -> plain(m.group(1))).toList();
        if (steps.isEmpty() && !task.paragraph) steps = PARAGRAPHS.matcher(body).results().map(m -> plain(m.group(1))).toList();
        if (steps.size() < task.first) return null;
        steps = steps.subList(task.first-1, Math.min(task.last,steps.size()));
        if (steps.size()==1) steps = List.of(steps.getFirst().split("(?<=[.!?؟])\\s+"));
        return new Guide(task.chapter,plain(title),heading,steps);
    }
}
