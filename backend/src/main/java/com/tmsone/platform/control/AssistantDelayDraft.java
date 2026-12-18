package com.tmsone.platform.control;

import com.tmsone.platform.assistant.AssistantDraftAction;
import com.tmsone.platform.control.AssistantQueries.Late;
import com.tmsone.platform.control.ControlTowerTypes.Scope;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DecimalStyle;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@Component
class AssistantDelayDraft implements AssistantDraftAction {
    private final AssistantQueries queries;
    private final JdbcTemplate jdbc;

    AssistantDelayDraft(AssistantQueries queries, JdbcTemplate jdbc) {
        this.queries = queries;
        this.jdbc = jdbc;
    }

    @Override
    public boolean supports(Kind kind) {
        return kind==Kind.DELAY_MESSAGE;
    }

    @Override
    public Map<String,List<Option>> options(Context scope, Kind kind, String reference) {
        return Map.of("orders",queries.late(scope(scope),100,null,reference).rows().stream()
            .map(row -> new Option(row.orderId().toString(),row.orderRef(),row.customer()+" · "+row.destination()))
            .toList());
    }

    @Override
    public Review preview(Context context, Kind kind, JsonNode input) {
        UUID id = orderId(input);
        String language = input.path("language").asText("");
        if (!Set.of("en","ar").contains(language)) throw invalid("Choose English or Arabic");
        JsonNode custom = input.path("message");
        if (!custom.isMissingNode() && !custom.isTextual()) throw invalid("Enter message text");
        String message = custom.asText("").strip();
        if (message.length()>1000) throw invalid("Enter a message up to 1000 characters");

        Scope scope = scope(context);
        Late row = queries.late(scope,1,id,null).rows().stream().findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,"This order no longer qualifies as a delayed shipment"));
        boolean currentEta = row.eta()!=null && row.eta().isAfter(scope.now());
        Map<String,Object> details = new LinkedHashMap<>();
        details.put("order",row.orderRef());
        details.put("customer",row.customer());
        details.put("trip",row.tripRef());
        details.put("promisedAt",row.scheduledAt().toString());
        details.put("timezone",scope.timezone().getId());
        details.put("language",language);
        if (currentEta) {
            details.put("eta",row.eta().toString());
            details.put("delayMinutes",Duration.between(row.scheduledAt(),row.eta()).plusSeconds(59).toMinutes());
        }
        details.put("message",message.isBlank() ? defaultMessage(row,currentEta,language.equals("ar")) : message);
        return new Review(row.orderRef(),details);
    }

    @Override
    public Result apply(Context context, Kind kind, JsonNode input, Review review, UUID requestId) {
        return new Result(review.reference(),"orders",orderId(input));
    }

    private Scope scope(Context context) {
        return jdbc.queryForObject("""
            SELECT b.timezone,t.currency FROM branches b JOIN tenants t ON t.id=b.tenant_id
            WHERE b.tenant_id=? AND b.id=? AND b.active
            """,(rs,row) -> new Scope(context.tenantId(),context.branchId(),ZoneId.of(rs.getString("timezone")),
            rs.getString("currency").strip(),Set.of(),Instant.now()),context.tenantId(),context.branchId());
    }

    private static UUID orderId(JsonNode input) {
        try {
            return UUID.fromString(input.path("orderId").asText(""));
        } catch (IllegalArgumentException failure) {
            throw invalid("Select a delayed order");
        }
    }

    private static String defaultMessage(Late row, boolean currentEta, boolean arabic) {
        if (arabic) {
            String timing = currentEta
                ? "موعد الوصول المتوقع هو "+display(row.eta(),true)+" بتوقيت الفرع."
                : "سنعلمكم بموعد الوصول الجديد عند تأكيده.";
            return "مرحبًا، تأخر تسليم طلب النقل "+row.orderRef()+". "+timing+" شكرًا لتفهمكم.";
        }
        String timing = currentEta
            ? "The current estimated arrival is "+display(row.eta(),false)+" (local branch time)."
            : "We will share a revised arrival time once confirmed.";
        return "Hello, delivery for transport order "+row.orderRef()+" is delayed. "+timing+" Thank you for your patience.";
    }

    private static String display(LocalDateTime date, boolean arabic) {
        Locale locale = arabic ? Locale.forLanguageTag("ar") : Locale.ENGLISH;
        return date.format(DateTimeFormatter.ofPattern(arabic ? "d MMM uuuu، HH:mm" : "d MMM uuuu, HH:mm",locale)
            .withDecimalStyle(DecimalStyle.of(locale)));
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);
    }
}
