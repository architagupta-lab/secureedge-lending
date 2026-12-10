package in.secureedge.lending.lms.reporting.service;

import in.secureedge.lending.lms.reporting.repository.RegulatoryReturnJdbcRepository;
import in.secureedge.lending.lms.reporting.repository.RegulatoryReturnJdbcRepository.Return;
import in.secureedge.lending.lms.reporting.repository.RegulatoryReturnJdbcRepository.Run;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Regulatory returns (Blueprint 13.1b). A return is an existing report generated for a month-end and kept with its run
 * history. The bank's formats (XBRL / CIMS) are not available yet, so the output is the report's CSV; a format adapter can
 * replace it later without changing the schedule or the history. The month-end job generates every active return; an
 * authorised user can generate one on demand.
 */
@Service
@RequiredArgsConstructor
public class RegulatoryReturnService {

    private static final String AUDIT = "REGULATORY_RETURN";

    private final RegulatoryReturnJdbcRepository returns;
    private final ReportService reports;
    private final BusinessDateService businessDate;
    private final AuditApi audit;

    /** Every return with its latest run, for the screen. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> catalogue() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Return r : returns.findAll()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", r.code());
            m.put("title", r.title());
            m.put("reportCode", r.reportCode());
            m.put("active", r.active());
            List<Map<String, Object>> runs = returns.findRuns(r.id(), 1);
            m.put("latestRun", runs.isEmpty() ? null : runs.get(0));
            out.add(m);
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> runs(String code) {
        return returns.findRuns(find(code).id(), 24);
    }

    /** On-demand generation by an authorised user. {@code force} generates again when a run for that month-end exists. */
    @Transactional
    public Map<String, Object> generateOnDemand(String code, LocalDate asOf, boolean force, UserContext by) {
        Return r = find(code);
        if (!r.active()) {
            throw new BusinessException("RGR-103", "Return " + code + " is switched off");
        }
        if (asOf.isAfter(businessDate.today())) {
            throw new BusinessException("RGR-101", "asOf cannot be after the business date " + businessDate.today());
        }
        if (returns.anyLoans() && !returns.snapshotOnOrBefore(asOf)) {
            throw new BusinessException("RGR-102", "There is no end-of-day portfolio snapshot on or before " + asOf);
        }
        Run run = generate(r, asOf, force);
        audit.record(AUDIT, r.id(), "GENERATED", null, Map.of("code", code, "asOf", asOf.toString(), "requestId", run.requestId(),
                "by", by.username()));
        return Map.of("code", code, "asOf", asOf, "requestId", run.requestId(), "status", run.status());
    }

    /** Month-end job: generates one return; idempotent per return and month-end, and retries a failed one. */
    @Transactional
    public void generateForMonthEnd(Long returnId, LocalDate asOf) {
        Return r = returns.findById(returnId).orElseThrow();
        generate(r, asOf, false);
    }

    private Run generate(Return r, LocalDate asOf, boolean force) {
        var existing = returns.findRun(r.id(), asOf);
        if (existing.isPresent() && !force && !"FAILED".equals(existing.get().status())) {
            return existing.get();
        }
        String params = "PERIOD".equals(r.paramStyle())
                ? "{\"from\":\"" + asOf.withDayOfMonth(1) + "\",\"to\":\"" + asOf + "\"}"
                : "{\"asOf\":\"" + asOf + "\"}";
        Long requestId = returns.insertRequest(r.reportCode(), params);
        reports.execute(requestId, UserContext.system()); // a failed report is recorded on the request, not thrown
        if (existing.isPresent()) {
            returns.updateRunRequest(existing.get().id(), requestId);
        } else {
            returns.insertRun(r.id(), asOf, requestId);
        }
        return returns.findRun(r.id(), asOf).orElseThrow();
    }

    private Return find(String code) {
        return returns.findByCode(code).orElseThrow(() -> new NotFoundException("RGR-404", "Unknown regulatory return " + code));
    }
}
