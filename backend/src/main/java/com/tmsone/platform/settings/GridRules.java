package com.tmsone.platform.settings;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class GridRules {
    public static final int MAX_JSON_LENGTH = 4000;
    private static final int MAX_RULES = 8;
    private static final int MAX_VALUES = 12;
    private static final int MAX_VALUE_LENGTH = 160;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private GridRules() { }

    public enum Operator { CONTAINS, EQUALS, STARTS_WITH, GTE, LTE, EMPTY, NOT_EMPTY, ONE_OF }

    public record Rule(String column, Operator operator, String value, List<String> values) { }

    public static List<Rule> parse(String encoded) {
        if (encoded == null || encoded.isBlank()) return List.of();
        if (encoded.length() > MAX_JSON_LENGTH) throw invalidRules();
        JsonNode rules;
        try {
            rules = JSON.readTree(encoded);
        } catch (JacksonException invalid) {
            throw invalidRules();
        }
        if (rules == null || !rules.isArray() || rules.size() > MAX_RULES) throw invalidRules();
        List<Rule> result = new ArrayList<>(rules.size());
        for (JsonNode rule : rules) {
            if (!rule.isObject()) throw invalidRules();
            String column = requiredText(rule.get("column"));
            Operator operator = switch (requiredText(rule.get("operator"))) {
                case "contains" -> Operator.CONTAINS;
                case "equals" -> Operator.EQUALS;
                case "startsWith" -> Operator.STARTS_WITH;
                case "gte" -> Operator.GTE;
                case "lte" -> Operator.LTE;
                case "empty" -> Operator.EMPTY;
                case "notEmpty" -> Operator.NOT_EMPTY;
                case "oneOf" -> Operator.ONE_OF;
                default -> throw invalidRules();
            };
            if (operator == Operator.ONE_OF) {
                JsonNode values = rule.get("values");
                if (values == null || !values.isArray() || values.isEmpty() || values.size() > MAX_VALUES) throw invalidRules();
                List<String> choices = new ArrayList<>(values.size());
                for (JsonNode value : values) choices.add(requiredText(value));
                result.add(new Rule(column,operator,null,List.copyOf(choices)));
            } else {
                String value = operator == Operator.EMPTY || operator == Operator.NOT_EMPTY ? null : requiredText(rule.get("value"));
                result.add(new Rule(column,operator,value,List.of()));
            }
        }
        return List.copyOf(result);
    }

    public static String fold(String value) {
        String normalized = Normalizer.normalize(value.strip(),Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        var result = new StringBuilder(normalized.length());
        normalized.codePoints().forEach(code -> {
            if (code >= '٠' && code <= '٩' || code >= '۰' && code <= '۹') result.append(Character.digit(code,10));
            else result.appendCodePoint(code);
        });
        return result.toString();
    }

    public static String likeLiteral(String value) {
        return value.replace("!","!!").replace("%","!%").replace("_","!_");
    }

    private static String requiredText(JsonNode node) {
        if (node == null || !node.isTextual()) throw invalidRules();
        String value = node.asText().strip();
        if (value.isEmpty() || value.length() > MAX_VALUE_LENGTH || value.indexOf('\0') >= 0) throw invalidRules();
        return value;
    }

    private static ResponseStatusException invalidRules() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose valid column filters and values");
    }
}
