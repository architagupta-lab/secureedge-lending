package in.secureedge.lending.los.application.service;

import in.secureedge.lending.los.application.dto.ApplicationViews.ApplicantView;
import in.secureedge.lending.los.application.dto.ApplicationViews.HistoryView;
import in.secureedge.lending.los.application.dto.ApplicationViews.ListItem;
import in.secureedge.lending.los.application.model.Applicant;
import in.secureedge.lending.los.application.model.EmploymentIncome;
import in.secureedge.lending.los.application.model.LoanApplication;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.customer.api.CustomerSummaryDto;
import in.secureedge.lending.platform.user.api.UserApi;
import java.util.Objects;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Entity -> view mapping. Hand-written (not MapStruct) because applicant views combine data from
 * the customer module; switch to MapStruct if mappings become purely structural.
 */
@Component
@RequiredArgsConstructor
class ApplicationViewMapper {

    private final CustomerApi customers;
    private final UserApi users;

    ListItem toListItem(LoanApplication a) {
        return new ListItem(a.getId(), a.getApplicationNo(), a.getPrimaryApplicantName(), a.getProductCode(),
                a.getBranchId(), a.getChannel().name(), a.getRequestedAmount(), a.getTenureMonths(),
                a.getStatus().name(), a.getApplicationDate(), a.getStageEnteredAt());
    }

    List<ApplicantView> applicants(LoanApplication a) {
        return a.getApplicants().stream().map(this::applicant).toList();
    }

    List<HistoryView> history(LoanApplication a) {
        Map<Long, String> names = users.displayNames(a.getHistory().stream()
                .map(h -> h.getUserId()).filter(Objects::nonNull).collect(java.util.stream.Collectors.toSet()));
        return a.getHistory().stream()
                .map(h -> new HistoryView(h.getFromStatus() == null ? null : h.getFromStatus().name(),
                        h.getToStatus().name(), h.getAction(), h.getUserId(),
                        h.getUserId() == null ? null : names.getOrDefault(h.getUserId(), "User #" + h.getUserId()),
                        h.getRemarks(),
                        h.getStageDurationSeconds(), h.getAt()))
                .toList();
    }

    /** Audit payload: business fields only, no PII. */
    Map<String, Object> auditSnapshot(LoanApplication a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("applicationNo", a.getApplicationNo());
        m.put("status", a.getStatus().name());
        m.put("productCode", a.getProductCode());
        m.put("requestedAmount", a.getRequestedAmount());
        m.put("tenureMonths", a.getTenureMonths());
        m.put("purpose", a.getPurpose());
        EmploymentIncome e = a.primaryApplicant().getEmployment();
        m.put("primaryMonthlyIncome", e == null ? null : e.getMonthlyIncome());
        return m;
    }

    private ApplicantView applicant(Applicant ap) {
        CustomerSummaryDto c = customers.findById(ap.getCustomerId()).orElse(null);
        EmploymentIncome e = ap.getEmployment();
        return new ApplicantView(ap.getId(), ap.getRole().name(), ap.getRelationship(), ap.getDisplayName(),
                ap.getCustomerId(), c == null ? null : c.cifNo(), c == null ? null : c.dob(),
                c == null ? null : c.panMasked(), c == null ? null : c.mobileMasked(),
                c == null ? null : c.emailMasked(), ap.isIncomeConsidered(),
                e == null ? null : e.getType().name(), e == null ? null : e.getEmployer(),
                e == null ? null : e.getMonthlyIncome());
    }
}
