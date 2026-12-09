package in.secureedge.lending.platform.product.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.product.repository.ProductJdbcRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * External benchmark rates for floating-rate loans (Blueprint 5.1.6 ROI reset, 8.1 cfg_loan_product.benchmark).
 * A new rate is entered by a maker and takes effect only once a checker approves it; loans reset against the
 * APPROVED rate in force on the business date.
 */
@Service
@RequiredArgsConstructor
public class BenchmarkRateService {

    private static final String AUDIT = "CFG_BENCHMARK_RATE";

    private final ProductJdbcRepository repository;
    private final AuditApi audit;

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(String benchmark) {
        return repository.listBenchmarkRates(benchmark);
    }

    @Transactional
    public Map<String, Object> create(String benchmark, BigDecimal rate, LocalDate effectiveFrom, String remarks,
            UserContext user) {
        if (rate.signum() <= 0 || rate.compareTo(BigDecimal.valueOf(30)) > 0) {
            throw new BusinessException("BMR-101", "Benchmark rate must be between 0 and 30 percent");
        }
        if (repository.benchmarkRateExists(benchmark, effectiveFrom)) {
            throw new BusinessException("BMR-102", benchmark + " already has a rate from " + effectiveFrom);
        }
        Long id = repository.insertBenchmarkRate(benchmark, rate, effectiveFrom, remarks, user.userId());
        audit.record(AUDIT, id, "CREATED", null, Map.of("benchmark", benchmark, "rate", rate, "effectiveFrom", effectiveFrom));
        return repository.getBenchmarkRate(id);
    }

    @Transactional
    public Map<String, Object> decide(Long id, String action, UserContext user) {
        Map<String, Object> r = repository.lockPendingBenchmarkRate(id)
                .orElseThrow(() -> new NotFoundException("BMR-404", "No pending benchmark rate " + id));
        if (Objects.equals(((Number) r.get("created_by")).longValue(), user.userId())) {
            throw new AccessDeniedBusinessException("BMR-103", "Maker-checker: the maker cannot approve the rate");
        }
        String status = "APPROVE".equals(action) ? "APPROVED" : "REJECTED";
        repository.decideBenchmarkRate(id, status, user.userId());
        audit.record(AUDIT, id, status, null, Map.of("benchmark", r.get("benchmark"), "rate", r.get("rate")));
        return repository.getBenchmarkRate(id);
    }
}
