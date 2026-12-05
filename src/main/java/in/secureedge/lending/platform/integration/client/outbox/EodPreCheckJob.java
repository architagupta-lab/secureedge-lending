package in.secureedge.lending.platform.integration.client.outbox;

import in.secureedge.lending.platform.batch.api.EodJob;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * EOD #1 (Blueprint 13.1 "check pending receipts / unposted outbox, lock the day"). Money that left or is
 * leaving the bank must be settled before the day closes: any CBS payout (disbursal, refund) still PENDING in the
 * outbox stops EOD. Receipts in this system post synchronously, so there is no pending-receipt state to wait for.
 * When this job completes the runner locks the day: money postings are refused and the outbox pauses.
 */
@Component
@RequiredArgsConstructor
class EodPreCheckJob implements EodJob {

    static final List<String> MONEY_EVENTS = List.of("CBS_DISBURSE", "CBS_REFUND");

    private final JdbcTemplate jdbc;

    @Override
    public int order() {
        return 10;
    }

    @Override
    public String name() {
        return "EodPreCheckJob";
    }

    @Override
    public boolean locksDay() {
        return true;
    }

    @Override
    public List<Long> items(LocalDate d) {
        return List.of(0L);
    }

    @Override
    public void process(Long ignored, LocalDate d) {
        Long pending = jdbc.queryForObject("""
                select count(*) from int_outbox where status = 'PENDING' and event_type in ('CBS_DISBURSE','CBS_REFUND')""",
                Long.class);
        if (pending != null && pending > 0) {
            throw new IllegalStateException(pending + " CBS payout(s) still pending in the outbox - let them settle "
                    + "(or fail and be handled) before EOD; see docs/runbooks/eod-failure.md");
        }
    }
}
