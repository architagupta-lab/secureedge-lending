package in.secureedge.lending.platform.communication.repository;

import in.secureedge.lending.platform.communication.journey.JourneyEngine;
import in.secureedge.lending.platform.communication.journey.JourneyEngine.Step;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of JourneyAdminService, JourneyEngine: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class JourneyJdbcRepository {

    private final JdbcTemplate jdbc;

    public List<Map<String, Object>> findJourneys() {
        return jdbc.queryForList("select code, name, active from com_journey order by code");
    }

    public List<Map<String, Object>> findJourneySteps() {
        return jdbc.queryForList("""
                select id, journey_code, step_no, trigger, offset_days, dpd_from, dpd_to, condition, channel, template_code, category,
                  mandatory, ai_enabled, to_char(hours_from, 'HH24:MI') as hours_from, to_char(hours_to, 'HH24:MI') as hours_to,
                  frequency_cap, fallback_channel, fallback_template, active, updated_at
                from com_journey_step order by journey_code, step_no""");
    }

    public List<Map<String, Object>> findFrequencyCaps() {
        return jdbc.queryForList("select channel, per_day, per_week from com_frequency_cap order by channel");
    }

    public List<Map<String, Object>> findTemplates() {
        return jdbc.queryForList("""
                select code, channel, language, subject, body, provider_template_id, approved from com_template order by code, channel, language""");
    }

    public Long insertJourneyStep(String journeyCode, Integer stepNo, String trigger, Integer offsetDays, Integer dpdFrom, Integer dpdTo, String condition,
            String channel, String templateCode, String category, Boolean mandatory, Boolean aiEnabled, String hoursFrom, String hoursTo,
            Integer frequencyCap, String fallbackChannel, String fallbackTemplate, Boolean active, Long userId, Timestamp updatedAt) {
        return jdbc.queryForObject("""
                insert into com_journey_step (journey_code, step_no, trigger, offset_days, dpd_from, dpd_to, condition, channel,
                  template_code, category, mandatory, ai_enabled, hours_from, hours_to, frequency_cap, fallback_channel,
                  fallback_template, active, updated_by, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::time, ?::time, ?, ?, ?, ?, ?, ?) returning id""", Long.class, journeyCode, stepNo, trigger,
                        offsetDays, dpdFrom, dpdTo, condition, channel, templateCode, category, mandatory, aiEnabled, hoursFrom, hoursTo, frequencyCap,
                        fallbackChannel, fallbackTemplate, active, userId, updatedAt);
    }

    public int updateJourneyStep(Integer offsetDays, Integer dpdFrom, Integer dpdTo, String condition, String channel, String templateCode, String category,
            Boolean mandatory, Boolean aiEnabled, String hoursFrom, String hoursTo, Integer frequencyCap, String fallbackChannel, String fallbackTemplate,
            Boolean active, Long userId, Timestamp updatedAt, Long id) {
        return jdbc.update("""
                update com_journey_step set offset_days = ?, dpd_from = ?, dpd_to = ?, condition = ?, channel = ?, template_code = ?,
                  category = ?, mandatory = ?, ai_enabled = ?, hours_from = ?::time, hours_to = ?::time, frequency_cap = ?,
                  fallback_channel = ?, fallback_template = ?, active = ?, updated_by = ?, updated_at = ? where id = ?""", offsetDays, dpdFrom, dpdTo,
                          condition, channel, templateCode, category, mandatory, aiEnabled, hoursFrom, hoursTo, frequencyCap, fallbackChannel,
                          fallbackTemplate, active, userId, updatedAt, id);
    }

    public List<Map<String, Object>> findFrequencyCapByChannel(String channel) {
        return jdbc.queryForList("select per_day, per_week from com_frequency_cap where channel = ?", channel);
    }

    public int updateFrequencyCap(int perDay, int perWeek, String channel) {
        return jdbc.update("update com_frequency_cap set per_day = ?, per_week = ? where channel = ?", perDay, perWeek, channel);
    }

    public List<String> findApprovedTemplateBody(String code, String channel) {
        return jdbc.queryForList("""
                        select body from com_template where code = ? and channel = ? and approved
                        and (channel <> 'WHATSAPP' or provider_template_id is not null)""", String.class, code, channel);
    }

    public Long countApprovedScripts(String code) {
        return jdbc.queryForObject("select count(*) from com_script where code = ? and status = 'APPROVED'", Long.class, code);
    }

    public List<Map<String, Object>> findJourneyStepById(Long id) {
        return jdbc.queryForList("""
                select id, journey_code, step_no, trigger, offset_days, dpd_from, dpd_to, condition, channel, template_code, category,
                  mandatory, ai_enabled, to_char(hours_from, 'HH24:MI') as hours_from, to_char(hours_to, 'HH24:MI') as hours_to,
                  frequency_cap, fallback_channel, fallback_template, active from com_journey_step where id = ?""", id);
    }

    public LocalDate findLastSendDate(Long id, Long loanId, LocalDate episode) {
        return jdbc.query("""
                        select max(send_on) from com_message where step_id = ? and loan_account_id = ? and send_on >= ?
                        and dedupe_key not like '%/FB'""", rs -> rs.next() && rs.getDate(1) != null ? rs.getDate(1).toLocalDate() : null, id, loanId, episode);
    }

    public List<JourneyEngine.Step> findActiveSteps() {
        return jdbc.query("""
                select s.id, s.step_no, s.trigger, s.offset_days, s.dpd_from, s.dpd_to, s.condition, s.channel, s.template_code,
                  s.category, s.mandatory, s.ai_enabled, s.hours_from, s.hours_to, s.frequency_cap
                from com_journey_step s join com_journey j on j.code = s.journey_code
                where s.active and j.active order by s.journey_code, s.step_no""", (rs, i) -> new Step(rs.getLong(1), rs.getInt(2),
                rs.getString(3), rs.getInt(4), (Integer) rs.getObject(5, Integer.class), (Integer) rs.getObject(6, Integer.class),
                rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getBoolean(11), rs.getBoolean(12),
                rs.getTime(13).toLocalTime(), rs.getTime(14).toLocalTime(), rs.getInt(15)));
    }

    public int upsertMessage(Long loanId, Long customerId, Long id, String key, String channel, String template, String category, boolean mandatory,
            String params, String attachmentDocIds, LocalDate sendOn, LocalTime from, LocalTime to, LocalDate expiresOn, Long inference) {
        return jdbc.update("""
                insert into com_message (loan_account_id, customer_id, step_id, dedupe_key, channel, template_code, category, mandatory,
                  params, attachment_doc_ids, send_on, send_from, send_to, expires_on, status, ai_inference_id)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, 'QUEUED', ?) on conflict (dedupe_key) do nothing""", loanId, customerId, id, key,
                        channel, template, category, mandatory, params, attachmentDocIds, sendOn, from, to, expiresOn, inference);
    }

    public List<Integer> findPreferredContactHours(Long customerId) {
        return jdbc.queryForList("""
                select extract(hour from coalesce(read_at, sent_at) at time zone 'Asia/Kolkata')::int from com_message
                where customer_id = ? and (read_at is not null or status = 'REPLIED') order by id desc limit 20""", Integer.class, customerId);
    }
}
