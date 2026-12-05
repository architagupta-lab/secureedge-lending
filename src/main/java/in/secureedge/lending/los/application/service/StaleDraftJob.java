package in.secureedge.lending.los.application.service;

import in.secureedge.lending.platform.batch.api.EodJob;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * EOD #9 second half (Blueprint 13.1 "expire sanctions past validity; stale drafts"). The Blueprint 4.3 table only
 * allows DRAFT -> SUBMITTED / CANCELLED, so a draft untouched for N days (default 30, wall clock - drafts carry real
 * timestamps) is CANCELLED with the system reason STALE_DRAFT.
 */
@Component
@RequiredArgsConstructor
class StaleDraftJob implements EodJob {

    private final ApplicationService applications;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    @Value("${secureedge.los.draft-expiry-days:30}")
    private int expiryDays;

    @Override
    public int order() {
        return 91;
    }

    @Override
    public String name() {
        return "StaleDraftJob";
    }

    @Override
    public List<Long> items(LocalDate d) {
        return jdbc.queryForList("select id from los_application where status = 'DRAFT' and coalesce(updated_at, created_at) < ? order by id",
                Long.class, java.sql.Timestamp.from(clock.instant().minus(expiryDays, ChronoUnit.DAYS)));
    }

    @Override
    public void process(Long id, LocalDate d) {
        applications.cancelStaleDraft(id, expiryDays);
    }
}
