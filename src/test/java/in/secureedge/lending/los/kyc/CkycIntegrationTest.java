package in.secureedge.lending.los.kyc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Task 40: CKYC search (automatic on submission) and download on the mock registry. The mock is driven by the PAN's
 * 4 digits: 0000 not found, 9999 outage, 3333 date of birth differs; a last digit 5 gives a Gaya address. OTP 123456.
 */
class CkycIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    private static final String DOB = "1990-02-14";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private LosJourney j;

    /** Creates and submits an application; waits for the automatic CKYC search. */
    private long submitted(String panDigits) throws Exception {
        j = new LosJourney(mvc, json);
        long id = j.create(new NewApp("PL_SALARIED", "300000", 36, panDigits, DOB, "80000"), LosJourney.pan(panDigits));
        mvc.perform(post("/api/v1/los/applications/" + id + "/submit").header("Authorization", j.maker))
                .andExpect(jsonPath("$.data.status").value("KYC_PENDING"));
        for (int i = 0; i < 80; i++) {
            if (!"NOT_RUN".equals(ckycRow(id).get("state").asText())) {
                return id;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("CKYC search did not run on submission");
    }

    private JsonNode ckycRow(long id) throws Exception {
        JsonNode s = j.body(mvc.perform(get("/api/v1/los/applications/" + id + "/kyc").header("Authorization", j.maker)));
        for (JsonNode c : s.at("/data/applicants/0/checks")) {
            if ("CKYC".equals(c.get("checkType").asText())) {
                return c;
            }
        }
        throw new AssertionError("no CKYC row");
    }

    private ResultActions send(String url, String body) throws Exception {
        return mvc.perform(post(url).header("Authorization", j.maker).contentType(JSON).content(body));
    }

    private JsonNode data(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString()).get("data");
    }

    private long requestOtp(String base, long applicant) throws Exception {
        JsonNode sent = data(send(base + "/download/request", "{\"applicantId\":" + applicant + ",\"consent\":true}")
                .andExpect(status().isOk()));
        assertThat(sent.get("status").asText()).isEqualTo("OTP_SENT");
        return sent.get("recordId").asLong();
    }

    private JsonNode verify(String base, long recordId, String otp) throws Exception {
        return data(send(base + "/download/verify", "{\"recordId\":" + recordId + ",\"otp\":\"" + otp + "\"}"));
    }

    @Test
    void searchDownloadLinkAndUseAddress() throws Exception {
        long id = submitted("4015");
        long applicant = j.primaryApplicantId(id);
        String base = "/api/v1/los/applications/" + id + "/kyc/ckyc";
        assertThat(ckycRow(id).get("state").asText()).isEqualTo("PASSED");
        assertThat(ckycRow(id).get("required").asBoolean()).isFalse();

        // the hit: masked number only, no personal details before the download
        JsonNode list = j.body(mvc.perform(get(base).header("Authorization", j.maker)).andExpect(status().isOk()));
        assertThat(list.at("/data").size()).isEqualTo(1);
        assertThat(list.at("/data/0/status").asText()).isEqualTo("FOUND");
        assertThat(list.at("/data/0/maskedCkycNo").asText()).matches("X{10}[0-9]{4}");
        assertThat(list.at("/data/0/details").isNull() || list.at("/data/0/details").isMissingNode()).isTrue();

        // download: consent, wrong OTP counts, right OTP downloads
        send(base + "/download/request", "{\"applicantId\":" + applicant + ",\"consent\":false}")
                .andExpect(jsonPath("$.code").value("KYC-113"));
        long recordId = requestOtp(base, applicant);
        send(base + "/" + recordId + "/use-address", "{\"type\":\"PERMANENT\"}").andExpect(jsonPath("$.code").value("KYC-115"));
        JsonNode wrong = verify(base, recordId, "000000");
        assertThat(wrong.at("/result/status").asText()).isEqualTo("OTP_INVALID");
        assertThat(wrong.at("/result/attemptsLeft").asInt()).isEqualTo(2);
        JsonNode ok = verify(base, recordId, "123456");
        assertThat(ok.at("/result/status").asText()).isEqualTo("DOWNLOADED");
        assertThat(ok.at("/result/record/details/dob").asText()).isEqualTo(DOB);
        assertThat(ok.at("/result/record/details/permanentAddress").asText()).contains("Gaya").endsWith("823001");
        assertThat(ok.at("/result/record/details/idDocuments").toString()).contains("PAN");
        send(base + "/download/verify", "{\"recordId\":" + recordId + ",\"otp\":\"123456\"}")
                .andExpect(jsonPath("$.code").value("KYC-114"));

        // the CKYC number is linked to the customer; the record is encrypted at rest; the PAN is not in the API log
        long customer = jdbc.queryForObject("select customer_id from los_applicant where id = ?", Long.class, applicant);
        String ckycNo = jdbc.queryForObject("select ckyc_no from cus_customer where id = ?", String.class, customer);
        assertThat(ckycNo).matches("5[0-9]{13}").endsWith(list.at("/data/0/maskedCkycNo").asText().substring(10));
        assertThat(jdbc.queryForObject("select record_json from los_ckyc_record where id = ?", String.class, recordId))
                .doesNotContain("Pipra").doesNotContain(ckycNo);
        String pan = jdbc.queryForObject("select count(*) from int_api_log where endpoint = 'ckyc/search' and request::text like "
                + "'%XXXXXX%' and reference_id like ?", String.class, "%/" + applicant + "/CKYC");
        assertThat(Integer.parseInt(pan)).isGreaterThanOrEqualTo(1);

        // the downloaded address becomes the customer's PERMANENT address (city / state from the pincode master)
        JsonNode addr = data(send(base + "/" + recordId + "/use-address", "{\"type\":\"PERMANENT\"}").andExpect(status().isOk()));
        assertThat(addr.get("city").asText()).isEqualTo("Gaya");
        assertThat(addr.get("type").asText()).isEqualTo("PERMANENT");
        mvc.perform(get(base + "/" + recordId).header("Authorization", j.maker))
                .andExpect(jsonPath("$.data.addressAppliedAs").value("PERMANENT"));

        // the same CKYC number found on another customer = possible duplicate: downloaded, but sent to the officer
        jdbc.update("update cus_customer set ckyc_no = null where id = ?", customer);
        long other = jdbc.queryForObject("select id from cus_customer where id <> ? and ckyc_no is null order by id limit 1",
                Long.class, customer);
        jdbc.update("update cus_customer set ckyc_no = ? where id = ?", ckycNo, other);
        send("/api/v1/los/applications/" + id + "/kyc/CKYC", "{\"applicantId\":" + applicant + "}").andExpect(status().isOk());
        long again = requestOtp(base, applicant);
        assertThat(again).isNotEqualTo(recordId);
        JsonNode dup = verify(base, again, "123456");
        assertThat(dup.at("/result/status").asText()).isEqualTo("DOWNLOADED_REVIEW");
        assertThat(dup.at("/result/messages/0").asText()).contains("already belongs to customer");
        assertThat(ckycRow(id).get("state").asText()).isEqualTo("REVIEW");
        assertThat(jdbc.queryForObject("select ckyc_no from cus_customer where id = ?", String.class, customer)).isNull();
        jdbc.update("update cus_customer set ckyc_no = null where id = ?", other);
    }

    @Test
    void notFoundOutageDobMismatchAndLock() throws Exception {
        // not in CKYC: the check fails (not required, so KYC can still complete with documents); nothing to download
        long nf = submitted("0000");
        assertThat(ckycRow(nf).get("state").asText()).isEqualTo("FAILED");
        send("/api/v1/los/applications/" + nf + "/kyc/ckyc/download/request",
                "{\"applicantId\":" + j.primaryApplicantId(nf) + ",\"consent\":true}").andExpect(jsonPath("$.code").value("KYC-112"));

        // registry down: officer review; re-running by hand is allowed
        long down = submitted("9999");
        assertThat(ckycRow(down).get("state").asText()).isEqualTo("REVIEW");
        send("/api/v1/los/applications/" + down + "/kyc/CKYC", "{\"applicantId\":" + j.primaryApplicantId(down) + "}")
                .andExpect(status().isOk());
        assertThat(ckycRow(down).get("attempts").asInt()).isEqualTo(2);

        // the registry's date of birth differs: downloaded, sent to the officer
        long dob = submitted("3333");
        String base = "/api/v1/los/applications/" + dob + "/kyc/ckyc";
        long applicant = j.primaryApplicantId(dob);
        JsonNode r = verify(base, requestOtp(base, applicant), "123456");
        assertThat(r.at("/result/status").asText()).isEqualTo("DOWNLOADED_REVIEW");
        assertThat(r.at("/result/messages").toString()).contains("Date of birth");
        assertThat(ckycRow(dob).get("state").asText()).isEqualTo("REVIEW");

        // three wrong OTPs lock the download; a new search gives a fresh hit
        long lock = submitted("4021");
        base = "/api/v1/los/applications/" + lock + "/kyc/ckyc";
        applicant = j.primaryApplicantId(lock);
        long rec = requestOtp(base, applicant);
        verify(base, rec, "111111");
        verify(base, rec, "222222");
        assertThat(verify(base, rec, "333333").at("/result/status").asText()).isEqualTo("LOCKED");
        send(base + "/download/request", "{\"applicantId\":" + applicant + ",\"consent\":true}")
                .andExpect(jsonPath("$.code").value("KYC-114"));
        send("/api/v1/los/applications/" + lock + "/kyc/CKYC", "{\"applicantId\":" + applicant + "}").andExpect(status().isOk());
        long fresh = requestOtp(base, applicant);
        assertThat(fresh).isNotEqualTo(rec);
        assertThat(verify(base, fresh, "123456").at("/result/status").asText()).isEqualTo("DOWNLOADED");
        assertThat(j.body(mvc.perform(get(base).header("Authorization", j.maker))).at("/data").size()).isEqualTo(2);

        // other branch staff cannot see it; KYC actions only while KYC is pending
        mvc.perform(get(base).header("Authorization", j.login("bcagent"))).andExpect(status().isNotFound());
        jdbc.update("update los_application set status = 'CREDIT_ASSESSMENT' where id = ?", lock);
        send(base + "/download/request", "{\"applicantId\":" + applicant + ",\"consent\":true}")
                .andExpect(jsonPath("$.code").value("KYC-101"));
    }
}
