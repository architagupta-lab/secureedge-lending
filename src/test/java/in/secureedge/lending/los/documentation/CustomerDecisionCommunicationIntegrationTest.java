package in.secureedge.lending.los.documentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.integration.client.email.MockEmailAdapter;
import in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The customer hears about the credit decision: a rejection letter (main reason, grievance and RBI Ombudsman route) is
 * stored and sent by e-mail with an SMS; a sanction is sent by SMS and by e-mail with the sanction letter and KFS.
 */
class CustomerDecisionCommunicationIntegrationTest extends PostgresIntegrationTest {

    private static final String MOBILE = "9812340007";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;
    @Autowired MockEmailAdapter mail;

    @Test
    void rejectionIsSentInWritingWithTheMainReason() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        long id = j.create(new NewApp("PL_SALARIED", "300000", 36, "6123", "1988-02-02", "60000"), LosJourney.pan("6123"));
        String to = "reject" + id + "@example.com";
        jdbc.update("update cus_customer set email = ? where id = (select customer_id from los_applicant where application_id = ? "
                + "and role = 'PRIMARY')", to, id);
        mvc.perform(post("/api/v1/los/applications/" + id + "/submit").header("Authorization", j.maker)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/los/applications/" + id + "/kyc/reject").header("Authorization", j.analyst)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasonCode\":\"KYC_FAILED\",\"remarks\":\"Internal note: PAN name differs from bank\"}"))
                .andExpect(status().isOk());

        String appNo = jdbc.queryForObject("select application_no from los_application where id = ?", String.class, id);
        // the listener commits after the e-mail went out: wait for its audit row
        await(() -> jdbc.queryForObject("select count(*) from aud_audit_log where entity_type = 'LOS_DOCUMENTATION' and "
                + "action = 'REJECTION_COMMUNICATED' and entity_id = ?", Long.class, id) > 0);
        assertThat(mail.lastMail(to)).contains(appNo).contains("Main reason: KYC verification failed")
                .doesNotContain("Internal note");
        assertThat(mail.lastAttachments(to)).singleElement().asString().startsWith("Application-Decision-");
        assertThat(jdbc.queryForObject("select count(*) from doc_document where owner_type = 'LOS_APPLICATION' and owner_id = ? "
                + "and doc_type = 'REJECTION_LETTER'", Long.class, id)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select count(*) from ntf_notification where template_code = 'APPLICATION_REJECTED' "
                + "and reference_id = ?", Long.class, appNo + "/REJECTED")).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where entity_type = 'LOS_DOCUMENTATION' and "
                + "action = 'REJECTION_COMMUNICATED' and entity_id = ?", Long.class, id)).isEqualTo(1L);
    }

    @Test
    void sanctionIsSentWithTheSanctionLetterAndKfs() throws Exception {
        LosJourney j = new LosJourney(mvc, json);
        long id = j.create(new NewApp("PL_SALARIED", "300000", 36, "4321", "1987-07-07", "80000"), LosJourney.pan("4321"));
        String to = "sanction" + id + "@example.com";
        jdbc.update("update cus_customer set email = ? where id = (select customer_id from los_applicant where application_id = ? "
                + "and role = 'PRIMARY')", to, id);
        j.toCreditAssessment(id);
        j.completeCredit(id);
        j.submitUnderwriting(id, "300000", 36);
        j.sanctionAndAcceptKfs(id, sms);

        String appNo = jdbc.queryForObject("select application_no from los_application where id = ?", String.class, id);
        await(() -> mail.lastMail(to) != null);
        assertThat(mail.lastMail(to)).contains(appNo + " is sanctioned").contains("3,00,000.00").contains("11.5%");
        assertThat(mail.lastAttachments(to)).hasSize(2).anyMatch(f -> f.startsWith("Sanction-Letter-"))
                .anyMatch(f -> f.startsWith("KFS-"));
        assertThat(jdbc.queryForObject("select count(*) from ntf_notification where template_code = 'SANCTION_ISSUED' "
                + "and reference_id like ?", Long.class, appNo + "/%/SANCTIONED")).isEqualTo(1L);
        // the KFS OTP still arrives after the sanction SMS (the journey read it from the last SMS)
        assertThat(sms.lastMessage(MOBILE)).doesNotContain("is sanctioned");
    }

    private static void await(Supplier<Boolean> done) throws InterruptedException {
        for (int i = 0; i < 80 && !done.get(); i++) {
            Thread.sleep(150);
        }
    }
}
