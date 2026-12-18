package com.tmsone.platform.transport;

import static com.tmsone.platform.transport.DispatchPolicyTypes.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
class DispatchRuleEvaluation {
    record Credential(String code,LocalDate validThrough) { }
    record Conditions(boolean interBranch,boolean reefer,BigDecimal plannedWeight,BigDecimal ratedCapacity,
                      LocalDateTime plannedAt,List<Credential> credentials) { }

    List<Finding> evaluate(Rules rules,Evidence evidence,LocalDateTime now,Conditions facts) {
        EvidenceInput values = evidence==null ? null : evidence.values();
        return List.of(customs(rules,values,now.toLocalDate(),facts.interBranch()),
            weight(rules,values,now,facts),reefer(rules,values,now,facts.reefer()),credentialBuffer(rules,now.toLocalDate(),facts));
    }

    private Finding customs(Rules rules,EvidenceInput values,LocalDate day,boolean interBranch) {
        String key = "CUSTOMS";
        if (rules.customsMode()==Mode.OFF) return skip(key,"DISABLED");
        if (rules.customsScope()==CustomsScope.INTER_BRANCH && !interBranch) return skip(key,"NOT_APPLICABLE");
        if (values==null || values.customsClearance()==null) return issue(key,"CLEARANCE_MISSING",rules.customsMode(),false);
        if (values.customsClearance()!=Clearance.CLEARED) {
            return issue(key,values.customsClearance()==Clearance.HELD ? "CUSTOMS_HELD" : "CUSTOMS_PENDING",rules.customsMode(),false);
        }
        String reference = values.clearanceReference();
        LocalDate expiry = values.clearanceExpiresOn();
        if (expiry.isBefore(day)) return issue(key,"CLEARANCE_EXPIRED",rules.customsMode(),false,reference,expiry.toString());
        return pass(key,"CLEARANCE_VALID",reference,expiry.toString());
    }

    private Finding weight(Rules rules,EvidenceInput values,LocalDateTime now,Conditions facts) {
        String key = "WEIGHT";
        if (rules.weightMode()==Mode.OFF) return skip(key,"DISABLED");
        BigDecimal measured = values==null ? null : values.measuredWeightTonnes();
        BigDecimal rated = facts.ratedCapacity();
        if (measured!=null && rated!=null && measured.compareTo(rated)>0) {
            return issue(key,"RATED_CAPACITY_EXCEEDED",Mode.BLOCK,false,number(measured),number(rated));
        }
        BigDecimal limit = rules.maxWeightTonnes();
        if (facts.plannedWeight().compareTo(limit)>0) {
            return issue(key,"PLANNED_WEIGHT_EXCEEDED",rules.weightMode(),rules.weightException(),number(facts.plannedWeight()),number(limit));
        }
        if (measured==null) {
            return rules.weightReadingRequired() ? issue(key,"WEIGHT_READING_MISSING",rules.weightMode(),rules.weightException())
                : pass(key,"PLANNED_WEIGHT_WITHIN_LIMIT",number(facts.plannedWeight()),number(limit));
        }
        if (!fresh(values.weightObservedAt(),now,rules.evidenceMaxAgeMinutes())) {
            return issue(key,"WEIGHT_READING_STALE",rules.weightMode(),rules.weightException(),number(measured));
        }
        if (measured.compareTo(limit)>0) {
            return issue(key,"MEASURED_WEIGHT_EXCEEDED",rules.weightMode(),rules.weightException(),number(measured),number(limit));
        }
        return pass(key,"MEASURED_WEIGHT_WITHIN_LIMIT",number(measured),number(limit));
    }

    private Finding reefer(Rules rules,EvidenceInput values,LocalDateTime now,boolean reefer) {
        String key = "REEFER";
        if (rules.reeferMode()==Mode.OFF) return skip(key,"DISABLED");
        if (!reefer) return skip(key,"NOT_APPLICABLE");
        BigDecimal reading = values==null ? null : values.reeferTemperatureC();
        if (reading==null) return issue(key,"TEMPERATURE_MISSING",rules.reeferMode(),rules.reeferException());
        if (!fresh(values.temperatureObservedAt(),now,rules.evidenceMaxAgeMinutes())) {
            return issue(key,"TEMPERATURE_STALE",rules.reeferMode(),rules.reeferException(),number(reading));
        }
        String min = number(rules.minTempC());
        String max = number(rules.maxTempC());
        if (reading.compareTo(rules.minTempC())<0 || reading.compareTo(rules.maxTempC())>0) {
            return issue(key,"TEMPERATURE_OUT_OF_RANGE",rules.reeferMode(),rules.reeferException(),number(reading),min,max);
        }
        return pass(key,"TEMPERATURE_IN_RANGE",number(reading),min,max);
    }

    private Finding credentialBuffer(Rules rules,LocalDate day,Conditions facts) {
        String key = "CREDENTIAL_BUFFER";
        if (rules.readinessMode()==Mode.OFF) return skip(key,"DISABLED");
        if (facts.credentials().isEmpty()) return skip(key,"NOT_APPLICABLE");
        LocalDate basis = facts.plannedAt()!=null && facts.plannedAt().toLocalDate().isAfter(day) ? facts.plannedAt().toLocalDate() : day;
        LocalDate minimum = basis.plusDays(rules.minimumValidityDays());
        List<String> expiring = facts.credentials().stream()
            .filter(asset -> asset.validThrough()!=null && asset.validThrough().isBefore(minimum))
            .map(asset -> asset.code()+" · "+asset.validThrough()).toList();
        return expiring.isEmpty() ? pass(key,"CREDENTIAL_BUFFER_MET",minimum.toString())
            : new Finding(key, outcome(rules.readinessMode()), "CREDENTIAL_BUFFER_SHORT", false, expiring);
    }

    private static boolean fresh(LocalDateTime instant,LocalDateTime now,int maxAge) {
        return instant!=null && !instant.isAfter(now) && !instant.isBefore(now.minusMinutes(maxAge));
    }
    private static String number(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
    private static Outcome outcome(Mode mode) { return mode==Mode.BLOCK ? Outcome.BLOCK : Outcome.WARN; }
    private static Finding pass(String key,String reason,String... evidence) {
        return new Finding(key,Outcome.PASS,reason,false,List.of(evidence));
    }
    private static Finding skip(String key,String reason) { return new Finding(key,Outcome.SKIP,reason,false,List.of()); }
    private static Finding issue(String key,String reason,Mode mode,boolean allowsException,String... evidence) {
        return new Finding(key,outcome(mode),reason,mode==Mode.BLOCK && allowsException,List.of(evidence));
    }
}
