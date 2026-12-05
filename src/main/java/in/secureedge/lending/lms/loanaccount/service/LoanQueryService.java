package in.secureedge.lending.lms.loanaccount.service;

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
import org.springframework.jdbc.core.JdbcTemplate;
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
    private final JdbcTemplate jdbc;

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
        m.put("disbursals", jdbc.queryForList("""
                select id, tranche_no, amount, mode, status, utr, value_date, failure_reason from lms_disbursal
                where loan_account_id = ? order by id""", id));
        m.put("dpdHistory", jdbc.queryForList("""
                select business_date, dpd, bucket, overdue_amount from lms_dpd_history where loan_account_id = ?
                order by business_date desc limit 30""", id));
        return m;
    }

    public List<Map<String, Object>> schedule(Long id, Integer version, UserContext user) {
        LoanAccount l = visible(id, user);
        return jdbc.queryForList("""
                select s.installment_no, s.due_date, s.opening_principal, s.interest, s.principal, s.emi, s.closing_principal,
                       d.principal_paid, d.interest_paid, d.fully_paid_date,
                       case when d.id is null and ? = 'CLOSED' then 'CLOSED'
                            when d.id is null then 'SCHEDULED' when d.fully_paid_date is not null then 'PAID'
                            when d.principal_paid + d.interest_paid > 0 then 'PARTIAL' else 'DUE' end as status
                from lms_repayment_schedule s
                left join lms_installment_due d on d.loan_account_id = s.loan_account_id and d.installment_no = s.installment_no
                where s.loan_account_id = ? and s.schedule_version = ? order by s.installment_no""",
                l.getStatus().name(), id, version != null ? version : Integer.valueOf(l.getScheduleVersion()));
    }

    public List<Map<String, Object>> ledger(Long id, LocalDate from, LocalDate to, UserContext user) {
        visible(id, user);
        return jdbc.queryForList("""
                select id, txn_no, txn_type, component, dr_cr, amount, value_date, posting_date, ref_no, installment_no
                from lms_ledger_entry where loan_account_id = ? and value_date between ? and ? order by id""",
                id, from == null ? LocalDate.of(1900, 1, 1) : from, to == null ? LocalDate.of(9999, 12, 31) : to);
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
