package in.secureedge.lending.los.application;

import static in.secureedge.lending.los.application.enums.ApplicationStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.secureedge.lending.los.application.model.ApplicationStateMachine;
import in.secureedge.lending.los.application.enums.ApplicationStatus;
import in.secureedge.lending.los.application.enums.Channel;
import in.secureedge.lending.los.application.model.LoanApplication;
import in.secureedge.lending.platform.common.exception.BusinessException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** Mirrors Blueprint table 4.3. If you change a transition, change the table and this test together. */
class ApplicationStateMachineTest {

    @ParameterizedTest
    @CsvSource({
            "DRAFT,SUBMITTED", "SUBMITTED,KYC_PENDING", "KYC_PENDING,KYC_VERIFIED", "KYC_PENDING,REJECTED",
            "KYC_VERIFIED,DOCS_PENDING", "DOCS_PENDING,CREDIT_ASSESSMENT", "CREDIT_ASSESSMENT,UNDERWRITING",
            "CREDIT_ASSESSMENT,REJECTED", "UNDERWRITING,PENDING_SANCTION", "UNDERWRITING,DEVIATION_APPROVAL",
            "DEVIATION_APPROVAL,PENDING_SANCTION", "DEVIATION_APPROVAL,REJECTED", "PENDING_SANCTION,SANCTIONED",
            "PENDING_SANCTION,REJECTED", "PENDING_SANCTION,QUERY_RAISED", "QUERY_RAISED,UNDERWRITING",
            "QUERY_RAISED,DOCS_PENDING", "SANCTIONED,CUSTOMER_ACCEPTED", "SANCTIONED,EXPIRED",
            "CUSTOMER_ACCEPTED,DOCUMENTATION", "DOCUMENTATION,PRE_DISBURSAL_CHECK",
            "PRE_DISBURSAL_CHECK,READY_FOR_DISBURSAL", "READY_FOR_DISBURSAL,DISBURSED"})
    void allowedTransitions(ApplicationStatus from, ApplicationStatus to) {
        assertThat(ApplicationStateMachine.canTransition(from, to)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"DRAFT,SANCTIONED", "SUBMITTED,DRAFT", "KYC_PENDING,SANCTIONED", "PENDING_SANCTION,DISBURSED",
            "SANCTIONED,PENDING_SANCTION", "DISBURSED,CANCELLED", "REJECTED,CANCELLED", "CANCELLED,DRAFT"})
    void forbiddenTransitions(ApplicationStatus from, ApplicationStatus to) {
        assertThat(ApplicationStateMachine.canTransition(from, to)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(ApplicationStatus.class)
    void everyNonFinalStatusCanBeCancelled(ApplicationStatus s) {
        assertThat(ApplicationStateMachine.canTransition(s, CANCELLED)).isEqualTo(!s.isFinal());
    }

    @Test
    void transitionRecordsHistoryAndStageTime() {
        Instant t0 = Instant.parse("2026-11-30T10:00:00Z");
        LoanApplication app = LoanApplication.draft("LOS/PAT001/2026/000001", Channel.BRANCH, 1L, "PL", 1L, 7L,
                new BigDecimal("100000.00"), 12, "MEDICAL", LocalDate.of(2026, 11, 30), 9L, "Ravi", t0);

        ApplicationStateMachine.transition(app, SUBMITTED, "SUBMIT", 7L, null, t0.plusSeconds(90));

        assertThat(app.getStatus()).isEqualTo(SUBMITTED);
        assertThat(app.getSubmittedAt()).isEqualTo(t0.plusSeconds(90));
        assertThat(app.getHistory()).hasSize(2);
        assertThat(app.getHistory().get(1).getStageDurationSeconds()).isEqualTo(90L);
        assertThat(app.getHistory().get(1).getFromStatus()).isEqualTo(DRAFT);
    }

    @Test
    void illegalTransitionThrowsLos120() {
        LoanApplication app = LoanApplication.draft("X", Channel.BRANCH, 1L, "PL", 1L, 7L, BigDecimal.TEN, 12,
                "MEDICAL", LocalDate.of(2026, 11, 30), 9L, "Ravi", Instant.now());
        assertThatThrownBy(() -> ApplicationStateMachine.transition(app, SANCTIONED, "X", 1L, null, Instant.now()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("DRAFT to SANCTIONED");
    }

    @Test
    void draftOnlyEditsAndSinglePrimary() {
        LoanApplication app = LoanApplication.draft("X", Channel.BRANCH, 1L, "PL", 1L, 7L, BigDecimal.TEN, 12,
                "MEDICAL", LocalDate.of(2026, 11, 30), 9L, "Ravi", Instant.now());
        assertThatThrownBy(() -> app.addApplicant(9L, in.secureedge.lending.los.application.enums.ApplicantRole.CO_APPLICANT,
                "SPOUSE", "Dup", true)).hasMessageContaining("already on the application");
        ApplicationStateMachine.transition(app, SUBMITTED, "SUBMIT", 7L, null, Instant.now());
        assertThatThrownBy(() -> app.updateLoanDetails(1L, "PL", BigDecimal.ONE, 12, "MEDICAL"))
                .hasMessageContaining("Only draft");
    }
}
