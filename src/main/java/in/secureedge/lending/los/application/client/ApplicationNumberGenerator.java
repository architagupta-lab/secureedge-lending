package in.secureedge.lending.los.application.client;

import in.secureedge.lending.los.application.repository.ApplicationJdbcRepository;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Generates LOS/{branchCode}/{year}/{6-digit running no}, e.g. LOS/PAT001/2026/000123.
 * One atomic UPSERT per call, so parallel requests never get the same number.
 */
@Component
@RequiredArgsConstructor
public class ApplicationNumberGenerator {

    private final ApplicationJdbcRepository applicationJdbcRepository;

    public String next(String branchCode, LocalDate businessDate) {
        int year = businessDate.getYear();
        Long next = applicationJdbcRepository.upsertApplicationCounter(branchCode, year);
        return "LOS/%s/%d/%06d".formatted(branchCode, year, next);
    }
}
