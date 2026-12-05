package in.secureedge.lending.platform.batch.service;

import in.secureedge.lending.platform.batch.repository.BusinessDateJdbcRepository;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Reads the single current row of bat_business_date (OPEN, or EOD while end of day holds the day). */
@Service
@RequiredArgsConstructor
class JdbcBusinessDateService implements BusinessDateService {

    private final BusinessDateJdbcRepository businessDateJdbcRepository;

    @Override
    public LocalDate today() {
        return businessDateJdbcRepository.getBusinessDate();
    }

    @Override
    public boolean isLocked() {
        return Boolean.TRUE.equals(businessDateJdbcRepository.isEodRunning());
    }
}
