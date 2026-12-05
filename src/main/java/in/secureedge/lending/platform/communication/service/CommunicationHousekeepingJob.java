package in.secureedge.lending.platform.communication.service;

import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.integration.api.VoicePort;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * EOD housekeeping for the communication layer: call recordings deleted at the end of their retention (default 180
 * days - Blueprint 16.5 "at least six months", confirm with compliance), lapsed pauses resolved, stale queued messages
 * expired, unpaid payment links expired. Item 0 is the bulk step; other items are calls whose recording is due.
 */
@Component
class CommunicationHousekeepingJob implements EodJob {

    private final JdbcTemplate jdbc;
    private final VoicePort voice;

    CommunicationHousekeepingJob(JdbcTemplate jdbc, VoicePort voice) {
        this.jdbc = jdbc;
        this.voice = voice;
    }

    @Override
    public int order() {
        return 118;
    }

    @Override
    public String name() {
        return "CommunicationHousekeepingJob";
    }

    @Override
    public List<Long> items(LocalDate d) {
        List<Long> items = new ArrayList<>();
        items.add(0L);
        items.addAll(jdbc.queryForList("select id from com_call where recording_key is not null and retain_until <= ?", Long.class, d));
        return items;
    }

    @Override
    @Transactional
    public void process(Long id, LocalDate d) {
        if (id == 0L) {
            jdbc.update("""
                    update com_pause set status = 'RESOLVED', resolved_at = now(), resolution = 'Pause period ended'
                    where status = 'ACTIVE' and paused_until < ?""", d.plusDays(1));
            jdbc.update("update com_message set status = 'EXPIRED', status_reason = 'NOT_SENT_IN_TIME' where status = 'QUEUED' and expires_on < ?",
                    d.plusDays(1));
            jdbc.update("update com_payment_link set status = 'EXPIRED' where status = 'ACTIVE' and expires_on <= ?", d);
            return;
        }
        String key = jdbc.queryForObject("select recording_key from com_call where id = ?", String.class, id);
        if (key != null) {
            voice.deleteRecording(key);
            jdbc.update("update com_call set recording_key = null where id = ?", id);
        }
    }
}
