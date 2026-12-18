package com.tmsone.platform.settings;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class GridSqlRules {
    private GridSqlRules() { }

    public enum ValueType { TEXT, NUMBER, DATE }
    public record Column(String expression, ValueType type) { }

    public static void appendRule(Column column, GridRules.Rule rule, StringBuilder where, List<Object> parameters) {
        where.append(" AND ");
        String field = column.expression();
        boolean textual = column.type() == ValueType.TEXT;
        switch (rule.operator()) {
            case EMPTY, NOT_EMPTY -> where.append(textual ? "NULLIF(BTRIM(" + field + "),'')" : field)
                .append(rule.operator() == GridRules.Operator.EMPTY ? " IS NULL" : " IS NOT NULL");
            case CONTAINS, STARTS_WITH -> {
                if (!textual) throw invalid("Choose a valid filter for this column");
                where.append(like(field, parameters, (rule.operator() == GridRules.Operator.CONTAINS ? "%" : "")
                    + GridRules.likeLiteral(GridRules.fold(rule.value())) + "%"));
            }
            case ONE_OF -> {
                if (!textual) throw invalid("Choose a valid filter for this column");
                where.append("lower(").append(field).append(") IN (")
                    .append(String.join(",", java.util.Collections.nCopies(rule.values().size(), "?"))).append(")");
                rule.values().stream().map(GridRules::fold).forEach(parameters::add);
            }
            case EQUALS, GTE, LTE -> compare(column, rule, where, parameters);
        }
    }

    private static void compare(Column column, GridRules.Rule rule, StringBuilder where, List<Object> parameters) {
        String field = column.expression();
        String operator = switch (rule.operator()) {
            case GTE -> ">=";
            case LTE -> "<=";
            default -> "=";
        };
        try {
            switch (column.type()) {
                case TEXT -> {
                    if (!"=".equals(operator)) throw invalid("Choose a valid filter for this column");
                    where.append("lower(").append(field).append(")=?");
                    parameters.add(GridRules.fold(rule.value()));
                }
                case NUMBER -> {
                    if (!rule.value().matches("[-+]?\\d{1,30}(?:\\.\\d{1,18})?")) throw invalid("Enter a valid filter number");
                    where.append(field).append(operator).append("?");
                    parameters.add(new BigDecimal(rule.value()));
                }
                case DATE -> {
                    LocalDate value = LocalDate.parse(rule.value());
                    if (value.getYear() < 1 || value.getYear() > 9999) throw invalid("Enter a valid filter date");
                    if ("=".equals(operator)) {
                        where.append("(").append(field).append(">=? AND ").append(field).append("<?)");
                        parameters.add(value);
                        parameters.add(value.plusDays(1));
                    } else if ("<=".equals(operator)) {
                        where.append(field).append("<?");
                        parameters.add(value.plusDays(1));
                    } else {
                        where.append(field).append(">=?");
                        parameters.add(value);
                    }
                }
            }
        } catch (DateTimeParseException invalid) {
            throw invalid("Enter a valid filter date");
        }
    }

    public static String like(String expression, List<Object> parameters, String pattern) {
        parameters.add(pattern);
        return "lower(cast(" + expression + " AS text)) LIKE ? ESCAPE '!'";
    }

    public static Column text(String expression) { return new Column(expression, ValueType.TEXT); }
    public static Column number(String expression) { return new Column(expression, ValueType.NUMBER); }
    public static Column date(String expression) { return new Column(expression, ValueType.DATE); }

    public static String clean(String value) {
        if (value == null) return "";
        if (value.length() > 160 || value.indexOf('\0') >= 0) throw invalid("Register filter values must be 160 characters or fewer");
        return value.strip();
    }

    public static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
