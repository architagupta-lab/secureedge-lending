package in.secureedge.lending.platform.masters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.integration.client.sms.MockSmsAdapter;
import in.secureedge.lending.support.LosJourney;
import in.secureedge.lending.support.LosJourney.NewApp;
import in.secureedge.lending.support.PostgresIntegrationTest;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 38: pincode and IFSC masters, customer addresses (with the sanction-to-disbursal lock and the area rules at
 * application time) and the remaining unique-number constraints.
 */
class PincodeIfscAddressIntegrationTest extends PostgresIntegrationTest {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockSmsAdapter sms;

    private LosJourney j;
    private String admin;

    private void init() throws Exception {
        j = new LosJourney(mvc, json);
        admin = j.login("admin");
    }

    private String secondAdmin() throws Exception {
        long ho = jdbc.queryForObject("select id from mst_branch where code = 'HO001'", Long.class);
        return j.newUser("ADMIN", "HO001", ho);
    }

    private String appBody(String pan, String pincode) {
        return """
                {"channel":"BRANCH","productCode":"PL_SALARIED","branchCode":"PAT001","requestedAmount":200000,"tenureMonths":24,
                 "purpose":"PERSONAL_OTHER","primaryApplicant":{"name":"Area Test","dob":"1990-01-01","pan":"%s",
                 "mobile":"9812347777","employmentType":"SALARIED","monthlyIncome":70000%s}}"""
                .formatted(pan, pincode == null ? "" : ",\"address\":{\"line1\":\"5 Station Road\",\"pincode\":\"" + pincode + "\"}");
    }

    @Test
    void pincodeMasterAndNegativeAreaMakerChecker() throws Exception {
        init();
        String checker = secondAdmin();
        String pin = "845" + String.valueOf(System.nanoTime() % 1000 + 1000).substring(1);

        // lookups for any staff user
        mvc.perform(get("/api/v1/masters/pincodes/800001").header("Authorization", j.maker))
                .andExpect(jsonPath("$.data.city").value("Patna")).andExpect(jsonPath("$.data.stateCode").value("BR"));
        mvc.perform(get("/api/v1/masters/pincodes?q=Pat&state=BR").header("Authorization", j.maker))
                .andExpect(jsonPath("$.data[0].stateName").value("Bihar"));
        mvc.perform(get("/api/v1/masters/pincodes/999999").header("Authorization", j.maker)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/masters/pincodes/012345").header("Authorization", j.maker))
                .andExpect(jsonPath("$.code").value("PIN-101"));

        // maintenance: masters admin only
        String body = "{\"city\":\"Motihari\",\"district\":\"East Champaran\",\"stateCode\":\"BR\",\"stateName\":\"Bihar\"}";
        mvc.perform(put("/api/v1/admin/pincodes/" + pin).header("Authorization", j.maker).contentType(JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/admin/pincodes/" + pin).header("Authorization", admin).contentType(JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.serviceable").value(true))
                .andExpect(jsonPath("$.data.negativeArea").value(false));

        // negative area: requested by one admin, applied only when another approves
        String neg = "{\"negativeArea\":true,\"reason\":\"High delinquency cluster (Q3 review)\"}";
        long change = j.body(mvc.perform(post("/api/v1/admin/pincodes/" + pin + "/negative-area").header("Authorization", admin)
                .contentType(JSON).content(neg)).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("PENDING"))).at("/data/id").asLong();
        mvc.perform(post("/api/v1/admin/pincodes/" + pin + "/negative-area").header("Authorization", admin)
                .contentType(JSON).content(neg)).andExpect(jsonPath("$.code").value("PIN-103"));
        mvc.perform(get("/api/v1/masters/pincodes/" + pin).header("Authorization", j.maker))
                .andExpect(jsonPath("$.data.negativeArea").value(false));
        mvc.perform(post("/api/v1/admin/pincode-changes/" + change + "/approve").header("Authorization", admin))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PIN-104"));
        mvc.perform(post("/api/v1/admin/pincode-changes/" + change + "/approve").header("Authorization", checker)
                .contentType(JSON).content("{\"remarks\":\"Agreed\"}")).andExpect(jsonPath("$.data.status").value("APPROVED"));
        mvc.perform(get("/api/v1/masters/pincodes/" + pin).header("Authorization", j.maker))
                .andExpect(jsonPath("$.data.negativeArea").value(true))
                .andExpect(jsonPath("$.data.negativeReason").value("High delinquency cluster (Q3 review)"));
        mvc.perform(post("/api/v1/admin/pincode-changes/" + change + "/reject").header("Authorization", checker))
                .andExpect(jsonPath("$.code").value("PIN-106"));
        mvc.perform(post("/api/v1/admin/pincodes/" + pin + "/negative-area").header("Authorization", admin)
                .contentType(JSON).content(neg)).andExpect(jsonPath("$.code").value("PIN-105"));

        // a new application from that pincode is turned away
        mvc.perform(post("/api/v1/los/applications").header("Authorization", j.maker).contentType(JSON)
                .content(appBody(LosJourney.pan("3801"), pin))).andExpect(jsonPath("$.code").value("LOS-115"));

        // cleared again (rejected once, then approved), and a non-serviceable pincode is also turned away
        String clear = "{\"negativeArea\":false,\"reason\":\"Delinquency back to normal\"}";
        long rej = j.body(mvc.perform(post("/api/v1/admin/pincodes/" + pin + "/negative-area").header("Authorization", admin)
                .contentType(JSON).content(clear))).at("/data/id").asLong();
        mvc.perform(post("/api/v1/admin/pincode-changes/" + rej + "/reject").header("Authorization", checker))
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
        long ok = j.body(mvc.perform(post("/api/v1/admin/pincodes/" + pin + "/negative-area").header("Authorization", admin)
                .contentType(JSON).content(clear))).at("/data/id").asLong();
        mvc.perform(get("/api/v1/admin/pincode-changes").header("Authorization", checker))
                .andExpect(jsonPath("$.data[?(@.id == " + ok + ")].status").value("PENDING"));
        mvc.perform(post("/api/v1/admin/pincode-changes/" + ok + "/approve").header("Authorization", checker))
                .andExpect(status().isOk());
        assertThat(j.body(mvc.perform(get("/api/v1/admin/pincodes/" + pin + "/changes").header("Authorization", admin)))
                .at("/data").size()).isEqualTo(3);
        mvc.perform(put("/api/v1/admin/pincodes/" + pin).header("Authorization", admin).contentType(JSON)
                .content(body.replace("}", ",\"serviceable\":false}"))).andExpect(jsonPath("$.data.serviceable").value(false));
        mvc.perform(post("/api/v1/los/applications").header("Authorization", j.maker).contentType(JSON)
                .content(appBody(LosJourney.pan("3802"), pin))).andExpect(jsonPath("$.code").value("LOS-116"));

        // deactivated pincode cannot be used for an address
        mvc.perform(delete("/api/v1/admin/pincodes/" + pin).header("Authorization", admin))
                .andExpect(jsonPath("$.data.active").value(false));
        long cust = jdbc.queryForObject("select id from cus_customer order by id limit 1", Long.class);
        mvc.perform(put("/api/v1/customers/" + cust + "/addresses/OFFICE").header("Authorization", j.maker).contentType(JSON)
                .content("{\"line1\":\"Collectorate\",\"pincode\":\"" + pin + "\"}")).andExpect(jsonPath("$.code").value("ADDR-102"));
    }

    @Test
    void ifscMasterGuardsBankDetails() throws Exception {
        init();
        mvc.perform(get("/api/v1/masters/ifsc/sbin0001234").header("Authorization", j.maker))
                .andExpect(jsonPath("$.data.bankName").value("State Bank of India"))
                .andExpect(jsonPath("$.data.city").value("Patna"));
        mvc.perform(get("/api/v1/masters/ifsc/SBIN0009999").header("Authorization", j.maker)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/masters/ifsc/SBIN999").header("Authorization", j.maker))
                .andExpect(jsonPath("$.code").value("IFSC-101"));
        mvc.perform(get("/api/v1/masters/ifsc?bank=SBIN&place=Pat").header("Authorization", j.maker))
                .andExpect(jsonPath("$.data[0].ifsc").value("SBIN0001234"));
        mvc.perform(get("/api/v1/masters/ifsc").param("bank", "state bank").header("Authorization", j.maker))
                .andExpect(jsonPath("$.data.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(2)));
        mvc.perform(get("/api/v1/masters/ifsc").header("Authorization", j.maker)).andExpect(jsonPath("$.code").value("IFSC-104"));

        String ifsc = "PUNB0" + String.valueOf(System.nanoTime() % 1000000 + 1000000).substring(1);
        String body = """
                {"bankName":"Punjab National Bank","branchName":"Fraser Road","city":"Patna","district":"Patna","stateName":"Bihar","micr":"800024002"}""";
        mvc.perform(put("/api/v1/admin/ifsc/" + ifsc).header("Authorization", j.maker).contentType(JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/admin/ifsc/" + ifsc).header("Authorization", admin).contentType(JSON).content(body))
                .andExpect(jsonPath("$.data.bankCode").value("PUNB")).andExpect(jsonPath("$.data.active").value(true));

        // a branch can only use a known IFSC
        String ro = jdbc.queryForObject("select code from mst_branch where type = 'RO' order by id limit 1", String.class);
        String branch = """
                {"code":"BR-I%s","name":"IFSC test","ifsc":"%s","type":"BRANCH","parentCode":"%s","active":true}""";
        mvc.perform(post("/api/v1/admin/branches").header("Authorization", admin).contentType(JSON)
                .content(branch.formatted(ifsc.substring(6), "SEDG0999999", ro))).andExpect(jsonPath("$.code").value("IFSC-103"));
        mvc.perform(post("/api/v1/admin/branches").header("Authorization", admin).contentType(JSON)
                .content(branch.formatted(ifsc.substring(6), ifsc, ro))).andExpect(status().isCreated());

        // penny drop refuses an unknown or deactivated IFSC before calling the provider
        long id = j.create(new NewApp("PL_SALARIED", "300000", 36, "3803", "1987-07-07", "80000"), LosJourney.pan("3803"));
        mvc.perform(post("/api/v1/los/applications/" + id + "/submit").header("Authorization", j.maker)).andExpect(status().isOk());
        long primary = j.primaryApplicantId(id);
        String kyc = "/api/v1/los/applications/" + id + "/kyc/PENNY_DROP";
        for (int i = 0; i < 40; i++) {
            String s = j.body(mvc.perform(get("/api/v1/los/applications/" + id).header("Authorization", j.maker)))
                    .at("/data/status").asText();
            if ("KYC_PENDING".equals(s)) {
                break;
            }
            Thread.sleep(100);
        }
        String pd = "{\"applicantId\":" + primary + ",\"accountNumber\":\"50100012345678\",\"ifsc\":\"%s\"}";
        mvc.perform(post(kyc).header("Authorization", j.maker).contentType(JSON).content(pd.formatted("SBIN0009999")))
                .andExpect(jsonPath("$.code").value("IFSC-103"));
        mvc.perform(delete("/api/v1/admin/ifsc/" + ifsc).header("Authorization", admin))
                .andExpect(jsonPath("$.data.active").value(false));
        mvc.perform(post(kyc).header("Authorization", j.maker).contentType(JSON).content(pd.formatted(ifsc)))
                .andExpect(jsonPath("$.code").value("IFSC-103"));
        mvc.perform(post(kyc).header("Authorization", j.maker).contentType(JSON).content(pd.formatted("sbin0001234")))
                .andExpect(status().isOk());
    }

    @Test
    void customerAddressesAndTheSanctionLock() throws Exception {
        init();
        // the application address becomes the customer's CURRENT + communication address (city / state from master)
        long id = j.create(new NewApp("PL_SALARIED", "300000", 36, "3804", "1987-07-07", "80000"), LosJourney.pan("3804"));
        long cust = j.body(mvc.perform(get("/api/v1/los/applications/" + id).header("Authorization", j.maker)))
                .at("/data/applicants/0/customerId").asLong();
        String base = "/api/v1/customers/" + cust + "/addresses";
        JsonNode list = j.body(mvc.perform(get(base).header("Authorization", j.maker)).andExpect(status().isOk()));
        assertThat(list.at("/data").size()).isEqualTo(1);
        assertThat(list.at("/data/0/type").asText()).isEqualTo("CURRENT");
        assertThat(list.at("/data/0/city").asText()).isEqualTo("Patna");
        assertThat(list.at("/data/0/stateName").asText()).isEqualTo("Bihar");
        assertThat(list.at("/data/0/communication").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("select line1 from cus_address where customer_id = ? and type = 'CURRENT'",
                String.class, cust)).as("street encrypted at rest").doesNotContain("Gandhi");
        assertThat(jdbc.queryForObject("select new_value::text from aud_audit_log where entity_type = 'CUS_ADDRESS' "
                + "and entity_id = ? order by id desc limit 1", String.class, list.at("/data/0/id").asLong()))
                .as("audit without street lines").contains("800001").doesNotContain("Gandhi");

        // add / change / communication
        mvc.perform(put(base + "/PERMANENT").header("Authorization", j.maker).contentType(JSON)
                .content("{\"line1\":\"Village Pipra, Ward 4\",\"landmark\":\"Near Shiv Mandir\",\"pincode\":\"823001\"}"))
                .andExpect(jsonPath("$.data.city").value("Gaya")).andExpect(jsonPath("$.data.communication").value(false));
        mvc.perform(put(base + "/HOME").header("Authorization", j.maker).contentType(JSON)
                .content("{\"line1\":\"Somewhere\",\"pincode\":\"800001\"}")).andExpect(jsonPath("$.code").value("ADDR-101"));
        mvc.perform(put(base + "/OFFICE").header("Authorization", j.maker).contentType(JSON)
                .content("{\"line1\":\"Tech Park\",\"pincode\":\"999999\"}")).andExpect(jsonPath("$.code").value("ADDR-102"));
        mvc.perform(put(base + "/CURRENT").header("Authorization", j.maker).contentType(JSON)
                .content("{\"line1\":\"14 Fraser Road\",\"pincode\":\"800001\"}")).andExpect(jsonPath("$.code").value("ADDR-106"));
        mvc.perform(put(base + "/CURRENT").header("Authorization", j.login("auditor")).contentType(JSON)
                .content("{\"line1\":\"14 Fraser Road\",\"pincode\":\"800001\",\"reason\":\"Moved\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(put(base + "/CURRENT").header("Authorization", j.maker).contentType(JSON)
                .content("{\"line1\":\"12 Gandhi Maidan Road\",\"pincode\":\"800001\",\"reason\":\"Back to the old flat\"}"))
                .andExpect(status().isOk());
        mvc.perform(post(base + "/PERMANENT/communication").header("Authorization", j.maker))
                .andExpect(jsonPath("$.data.communication").value(true));
        mvc.perform(post(base + "/OFFICE/communication").header("Authorization", j.maker)).andExpect(status().isNotFound());
        mvc.perform(post(base + "/CURRENT/communication").header("Authorization", j.maker))
                .andExpect(jsonPath("$.data.communication").value(true));
        assertThat(jdbc.queryForObject("select count(*) from cus_address where customer_id = ? and communication",
                Integer.class, cust)).isEqualTo(1);

        // the address is printed on the sanction documents; between sanction and disbursal it is locked
        j.toCreditAssessment(id);
        j.completeCredit(id);
        j.submitUnderwriting(id, "300000", 36);
        j.sanctionAndAcceptKfs(id, sms);
        String app = "/api/v1/los/applications/" + id;
        JsonNode k = j.body(mvc.perform(get(app + "/kfs").header("Authorization", j.maker)));
        for (String doc : new String[] {"sanctionLetterDocId", "agreementDocId", "dpNoteDocId"}) {
            byte[] pdf = mvc.perform(get(app + "/documents/" + k.at("/data/kfs/" + doc).asLong() + "/download")
                    .header("Authorization", j.maker)).andReturn().getResponse().getContentAsByteArray();
            try (PDDocument d = Loader.loadPDF(pdf)) {
                assertThat(new PDFTextStripper().getText(d).replaceAll("\\s+", " ")).as(doc)
                        .contains("12 Gandhi Maidan Road", "Bihar - 800001");
            }
        }
        mvc.perform(put(base + "/CURRENT").header("Authorization", j.maker).contentType(JSON)
                .content("{\"line1\":\"New flat\",\"pincode\":\"800013\",\"reason\":\"Moved\"}"))
                .andExpect(jsonPath("$.code").value("ADDR-104"));
        mvc.perform(post(base + "/PERMANENT/communication").header("Authorization", j.maker))
                .andExpect(jsonPath("$.code").value("ADDR-104"));
        // repeating the same address is not a change, so it is allowed
        mvc.perform(put(base + "/CURRENT").header("Authorization", j.maker).contentType(JSON)
                .content("{\"line1\":\"12 Gandhi Maidan Road\",\"pincode\":\"800001\"}")).andExpect(status().isOk());
        mvc.perform(get(base).header("Authorization", j.login("auditor"))).andExpect(status().isOk()); // read-only view
    }

    @Test
    void submitNeedsTheBorrowerAddress() throws Exception {
        init();
        long id = j.body(mvc.perform(post("/api/v1/los/applications").header("Authorization", j.maker).contentType(JSON)
                .content(appBody(LosJourney.pan("3805"), null))).andExpect(status().isCreated())).at("/data/applicationId").asLong();
        mvc.perform(post("/api/v1/los/applications/" + id + "/submit").header("Authorization", j.maker))
                .andExpect(jsonPath("$.code").value("LOS-114"));
        long cust = j.body(mvc.perform(get("/api/v1/los/applications/" + id).header("Authorization", j.maker)))
                .at("/data/applicants/0/customerId").asLong();
        mvc.perform(put("/api/v1/customers/" + cust + "/addresses/CURRENT").header("Authorization", j.maker).contentType(JSON)
                .content("{\"line1\":\"House 7, Kankarbagh\",\"pincode\":\"800001\"}")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/los/applications/" + id + "/submit").header("Authorization", j.maker)).andExpect(status().isOk());
    }

    @Test
    void uniqueNumbersAreEnforced() {
        String sfx = String.valueOf(System.nanoTime() % 100000000);
        jdbc.update("insert into cus_customer (cif_no, type, name, ckyc_no, cbs_cif) values (?, 'INDIVIDUAL', 'U1', ?, ?)",
                "CIFU1" + sfx, "CKYC" + sfx, "CBS" + sfx);
        assertThatThrownBy(() -> jdbc.update("insert into cus_customer (cif_no, type, name, ckyc_no) values (?, 'INDIVIDUAL', 'U2', ?)",
                "CIFU2" + sfx, "CKYC" + sfx)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into cus_customer (cif_no, type, name, cbs_cif) values (?, 'INDIVIDUAL', 'U3', ?)",
                "CIFU3" + sfx, "CBS" + sfx)).isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("insert into cus_customer (cif_no, type, name) values (?, 'INDIVIDUAL', 'U4')", "CIFU4" + sfx); // nulls allowed
        assertThat(jdbc.queryForList("select indexname from pg_indexes where indexname in ('ux_sec_user_email', "
                + "'ux_lms_loan_account_cbs_account', 'ux_lms_loan_account_umrn', 'ux_lms_disbursal_utr', 'ux_lms_refund_utr', "
                + "'ux_cus_customer_ckyc_no', 'ux_cus_customer_cbs_cif', 'ux_cus_address_communication')", String.class))
                .hasSize(8);
    }
}
