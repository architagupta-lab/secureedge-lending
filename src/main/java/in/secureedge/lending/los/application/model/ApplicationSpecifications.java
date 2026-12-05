package in.secureedge.lending.los.application.model;

import in.secureedge.lending.los.application.enums.ApplicationStatus;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;
import org.springframework.data.jpa.domain.Specification;

/** Composable filters for the application list / work queue. */
public final class ApplicationSpecifications {

    private ApplicationSpecifications() {
    }

    public static Specification<LoanApplication> statusIn(Set<ApplicationStatus> statuses) {
        return (root, q, cb) -> statuses == null || statuses.isEmpty() ? null : root.get("status").in(statuses);
    }

    public static Specification<LoanApplication> branchIn(Set<Long> branchIds) {
        return (root, q, cb) -> branchIds == null ? null
                : branchIds.isEmpty() ? cb.disjunction() : root.get("branchId").in(branchIds);
    }

    public static Specification<LoanApplication> branchEquals(Long branchId) {
        return (root, q, cb) -> branchId == null ? null : cb.equal(root.get("branchId"), branchId);
    }

    public static Specification<LoanApplication> sourcedBy(Long userId) {
        return (root, q, cb) -> userId == null ? null : cb.equal(root.get("sourcedBy"), userId);
    }

    public static Specification<LoanApplication> dateBetween(LocalDate from, LocalDate to) {
        return (root, q, cb) -> {
            if (from == null && to == null) {
                return null;
            }
            if (from == null) {
                return cb.lessThanOrEqualTo(root.get("applicationDate"), to);
            }
            if (to == null) {
                return cb.greaterThanOrEqualTo(root.get("applicationDate"), from);
            }
            return cb.between(root.get("applicationDate"), from, to);
        };
    }

    /** Matches application number or primary applicant name (case-insensitive contains). */
    public static Specification<LoanApplication> text(String query) {
        return (root, q, cb) -> {
            if (query == null || query.isBlank()) {
                return null;
            }
            String like = "%" + query.trim().toLowerCase(Locale.ROOT).replace("%", "\\%") + "%";
            return cb.or(cb.like(cb.lower(root.get("applicationNo")), like),
                    cb.like(cb.lower(root.get("primaryApplicantName")), like));
        };
    }
}
