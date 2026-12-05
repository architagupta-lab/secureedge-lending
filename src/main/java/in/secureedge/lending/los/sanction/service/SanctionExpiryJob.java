package in.secureedge.lending.los.sanction.service;

import in.secureedge.lending.platform.batch.api.EodJob;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** EOD #9 (Blueprint 13.1): SANCTIONED -> EXPIRED after validity. */
@Component
@RequiredArgsConstructor
class SanctionExpiryJob implements EodJob {

    private final SanctionService sanctions;

    @Override
    public int order() {
        return 90;
    }

    @Override
    public String name() {
        return "SanctionExpiryJob";
    }

    @Override
    public List<Long> items(LocalDate businessDate) {
        return sanctions.dueForExpiry(businessDate);
    }

    @Override
    public void process(Long itemId, LocalDate businessDate) {
        sanctions.expireOne(itemId, businessDate);
    }
}
