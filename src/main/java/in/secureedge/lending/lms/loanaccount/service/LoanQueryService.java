package in.secureedge.lending.lms.loanaccount.service;

import in.secureedge.lending.lms.loanaccount.repository.LoanAccountJdbcRepository;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.lms.loanaccount.model.LoanAccount;
import in.secureedge.lending.lms.loanaccount.repository.LoanAccountRepository;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.dto.PageResponse;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side of the loan account, with branch data scope. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LoanQueryService {

    private final LoanAccountRepository loans;
    private final LoanAccountService service;
    private final DataScopeService dataScope;
    private final LoanAccountJdbcRepository loanAccountJdbcRepository;

    public PageResponse<LoanView> search(String status, Long branchId, Integer dpdFrom, Integer dpdTo, Long applicationId,
            UserContext user, int page, int size) {
        Specification<LoanAccount> spec = scope(user);
        if (status != null) {
            spec = spec.and((r, q, cb) -> cb.equal(r.get("status"), LoanAccount.Status.valueOf(status)));
        }
        if (branchId != null) {
            spec = spec.and((r, q, cb) -> cb.equal(r.get("branchId"), branchId));
        }
        if (dpdFrom != null) {
            spec = spec.and((r, q, cb) -> cb.greaterThanOrEqualTo(r.get("dpd"), dpdFrom));
        }
        if (dpdTo != null) {
            spec = spec.and((r, q, cb) -> cb.lessThanOrEqualTo(r.get("dpd"), dpdTo));
        }
        if (applicationId != null) {
            spec = spec.and((r, q, cb) -> cb.equal(r.get("applicationId"), applicationId));
        }
        return PageResponse.of(loans.findAll(spec, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id")))
                .map(LoanAccountService::view));
    }

    public Map<String, Object> detail(Long id, UserContext user) {
        LoanAccount l = visible(id, user);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("loan", LoanAccountService.view(l));
        m.put("balances", service.balances(id));
        m.put("openDues", service.openDues(id));
        m.put("disbursals", loanAccountJdbcRepository.findDisbursals(id));
        m.put("dpdHistory", loanAccountJdbcRepository.findDpdHistory(id));
        return m;
    }

    public List<Map<String, Object>> schedule(Long id, Integer version, UserContext user) {
        LoanAccount l = visible(id, user);
        return loanAccountJdbcRepository.findSchedule(l.getStatus().name(), id, version != null ? version : Integer.valueOf(l.getScheduleVersion()));
    }

    public List<Map<String, Object>> ledger(Long id, LocalDate from, LocalDate to, UserContext user) {
        visible(id, user);
        return loanAccountJdbcRepository.findLedger(id, from == null ? LocalDate.of(1900, 1, 1) : from, to == null ? LocalDate.of(9999, 12, 31) : to);
    }

    private LoanAccount visible(Long id, UserContext user) {
        LoanAccount l = loans.findById(id).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, l.getBranchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        return l;
    }

    private Specification<LoanAccount> scope(UserContext user) {
        Set<Long> ids = dataScope.accessibleBranchIds(user).orElse(null);
        return (r, q, cb) -> ids == null ? null : ids.isEmpty() ? cb.disjunction() : r.get("branchId").in(ids);
    }
}
