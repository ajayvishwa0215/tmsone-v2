package com.tmsone.platform.transport;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class DispatchPolicyTypes {
    private DispatchPolicyTypes() { }

    enum Mode { OFF, WARN, BLOCK }
    enum CustomsScope { ALL, INTER_BRANCH }
    enum Clearance { CLEARED, PENDING, HELD }
    enum Outcome { PASS, WARN, BLOCK, SKIP }

    record Rules(
        @NotNull Mode customsMode, @NotNull CustomsScope customsScope,
        @NotNull Mode weightMode, @DecimalMin("0.001") @DecimalMax("500") @Digits(integer=3,fraction=3) BigDecimal maxWeightTonnes,
        boolean weightReadingRequired, boolean weightException,
        @NotNull Mode reeferMode, @DecimalMin("-100") @DecimalMax("80") @Digits(integer=3,fraction=2) BigDecimal minTempC,
        @DecimalMin("-100") @DecimalMax("80") @Digits(integer=3,fraction=2) BigDecimal maxTempC,
        boolean reeferException, @NotNull @Min(1) @Max(1440) Integer evidenceMaxAgeMinutes,
        @NotNull Mode readinessMode, @NotNull @Min(1) @Max(90) Integer minimumValidityDays
    ) { }

    record DraftInput(@NotNull LocalDate effectiveOn, @NotBlank @Size(max=500) String changeReason,
                      @NotNull @Valid Rules rules) { }
    record EvidenceInput(
        @NotBlank @Size(max=240) String sourceReference,
        Clearance customsClearance, @Size(max=120) String clearanceReference, LocalDate clearanceExpiresOn,
        @DecimalMin("0.001") @DecimalMax("500") @Digits(integer=3,fraction=3) BigDecimal measuredWeightTonnes,
        @DecimalMin("-100") @DecimalMax("80") @Digits(integer=3,fraction=2) BigDecimal reeferTemperatureC,
        LocalDateTime weightObservedAt, LocalDateTime temperatureObservedAt
    ) { }
    record ExceptionInput(@NotBlank @Size(min=10,max=500) String reason, @NotNull UUID policyId, UUID evidenceId) { }

    record Policy(UUID id, int version, LocalDate effectiveOn, String changeReason, Rules rules,
                  UUID createdBy, String author, OffsetDateTime createdAt, String approver, OffsetDateTime publishedAt) { }
    record Registry(LocalDate businessDate, Policy active, boolean independentApproval, List<Policy> versions,
                    List<TripChoice> trips) { }
    record TripChoice(UUID id, String reference, String status) { }
    record Evidence(UUID id, EvidenceInput values, String acceptedBy, OffsetDateTime acceptedAt) { }
    record Finding(String rule, Outcome outcome, String reason, boolean exceptionAllowed, List<String> evidence) { }
    record ExceptionApproval(UUID id, String reason, String approvedBy, OffsetDateTime approvedAt) { }
    record Assessment(Policy policy, Evidence evidence, List<Finding> findings, ExceptionApproval exception, boolean mayApproveException) {
        boolean blocked() {
            return exception == null && findings.stream().anyMatch(finding -> finding.outcome() == Outcome.BLOCK);
        }
    }
    record PriorDecision(UUID id, int version, String outcome, String evaluatedBy, OffsetDateTime decidedAt,
                         Evidence evidence, ExceptionApproval exception, List<Finding> findings) { }
    record TripReview(Assessment current, List<PriorDecision> history) { }
}
