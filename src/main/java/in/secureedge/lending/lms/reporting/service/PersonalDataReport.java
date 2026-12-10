package in.secureedge.lending.lms.reporting.service;

import in.secureedge.lending.platform.privacy.api.PersonalDataContributor;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The lending part of a customer's DPDP data summary: loan applications (any role) and loan accounts, and the processors
 * their data went to, derived from the checks actually run. Read-only report SQL over LOS and LMS tables, like the other
 * reports in this module.
 */
@Component
@RequiredArgsConstructor
class PersonalDataReport implements PersonalDataContributor {

    /** KYC check type -> who received the data. */
    private static final Map<String, String> CHECK_PROCESSOR = Map.of(
            "PAN", "Verify Edge (PAN, bank account and UPI verification)",
            "UPI_NAME", "Verify Edge (PAN, bank account and UPI verification)",
            "PENNY_DROP", "Verify Edge (PAN, bank account and UPI verification)",
            "IFSC", "Verify Edge (PAN, bank account and UPI verification)",
            "CHEQUE_OCR", "Verify Edge (PAN, bank account and UPI verification)",
            "AADHAAR_OTP", "UIDAI through an Aadhaar authentication agency (Aadhaar OTP)",
            "CKYC", "CERSAI (Central KYC Records Registry)",
            "FRMS", "Fraud risk screening provider");

    private final JdbcTemplate jdbc;

    @Override
    public List<DataSection> describe(Long customerId) {
        List<DataSection> out = new ArrayList<>();
        Set<String> appShared = new LinkedHashSet<>();
        List<List<String>> apps = jdbc.query("""
                select a.id, a.application_no, a.product_code, p.role, a.requested_amount, a.status, a.application_date
                from los_applicant p join los_application a on a.id = p.application_id
                where p.customer_id = ? order by a.application_date desc, a.id desc""", (rs, i) -> List.of(
                rs.getString("application_no"), rs.getString("product_code"), rs.getString("role"),
                rs.getBigDecimal("requested_amount").toPlainString(), rs.getString("status"),
                rs.getDate("application_date").toString()), customerId);
        if (!apps.isEmpty()) {
            appShared.add("SMS and e-mail service providers (messages to you)");
            jdbc.queryForList("""
                    select distinct k.check_type from los_kyc_verification k join los_applicant p on p.id = k.applicant_id
                    where p.customer_id = ?""", String.class, customerId)
                    .forEach(t -> appShared.add(CHECK_PROCESSOR.getOrDefault(t, "Identity verification provider")));
            if (count("select count(*) from los_bureau_report where customer_id = ?", customerId) > 0) {
                appShared.add("Credit information company (credit report)");
            }
            if (count("""
                    select count(*) from los_esign e join los_applicant p on p.application_id = e.application_id
                    where p.customer_id = ? and p.role = 'PRIMARY'""", customerId) > 0) {
                appShared.add("eSign service provider (Aadhaar eSign of the loan agreement)");
            }
            if (count("""
                    select count(*) from los_mandate m join los_applicant p on p.application_id = m.application_id
                    where p.customer_id = ? and p.role = 'PRIMARY'""", customerId) > 0) {
                appShared.add("NPCI and the sponsor bank (e-NACH / UPI AutoPay mandate)");
            }
        }
        out.add(new DataSection("Loan applications", List.of("Application", "Product", "Role", "Amount asked (Rs)", "Status",
                "Date"), apps, List.copyOf(appShared)));

        List<List<String>> loans = jdbc.query("""
                select loan_no, sanctioned_amount, disbursed_amount, emi_amount, status from lms_loan_account
                where customer_id = ? order by id desc""", (rs, i) -> List.of(rs.getString(1),
                rs.getBigDecimal(2).toPlainString(), rs.getBigDecimal(3).toPlainString(), rs.getBigDecimal(4).toPlainString(),
                rs.getString(5)), customerId);
        out.add(new DataSection("Loan accounts", List.of("Loan", "Sanctioned (Rs)", "Disbursed (Rs)", "EMI (Rs)", "Status"), loans,
                loans.isEmpty() ? List.of() : List.of("Core banking system (disbursal and repayments)",
                        "Credit information companies (monthly credit reporting required by RBI)")));
        return out;
    }

    private long count(String sql, Long customerId) {
        Long n = jdbc.queryForObject(sql, Long.class, customerId);
        return n == null ? 0 : n;
    }
}
