package in.secureedge.lending.platform.communication.service;

import in.secureedge.lending.platform.communication.repository.CommunicationJdbcRepository;
import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.integration.api.VoicePort;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * EOD housekeeping for the communication layer: call recordings deleted at the end of their retention (default 180
 * days - Blueprint 16.5 "at least six months", confirm with compliance), lapsed pauses resolved, stale queued messages
 * expired, unpaid payment links expired. Item 0 is the bulk step; other items are calls whose recording is due.
 */
@Component
class CommunicationHousekeepingJob implements EodJob {

    private final CommunicationJdbcRepository communicationJdbcRepository;
    private final VoicePort voice;

    CommunicationHousekeepingJob(CommunicationJdbcRepository communicationJdbcRepository, VoicePort voice) {
        this.communicationJdbcRepository = communicationJdbcRepository;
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
        items.addAll(communicationJdbcRepository.findCallsWithExpiredRecordings(d));
        return items;
    }

    @Override
    @Transactional
    public void process(Long id, LocalDate d) {
        if (id == 0L) {
            communicationJdbcRepository.resolveExpiredPauses(d.plusDays(1));
            communicationJdbcRepository.expireUnsentMessages(d.plusDays(1));
            communicationJdbcRepository.expirePaymentLinks(d);
            return;
        }
        String key = communicationJdbcRepository.getRecordingKey(id);
        if (key != null) {
            voice.deleteRecording(key);
            communicationJdbcRepository.clearRecordingKey(id);
        }
    }
}
