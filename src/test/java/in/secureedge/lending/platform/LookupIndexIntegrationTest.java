package in.secureedge.lending.platform;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.support.PostgresIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * Every lookup column (*_id that points at another row) leads some index. A missing one is invisible on test data and
 * quadratic at bank scale: lms_loan_account.customer_id made borrower-level EOD classification ~10^10 row reads at
 * 1 lakh loans (found by EodPerformanceTest).
 */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class LookupIndexIntegrationTest extends PostgresIntegrationTest {

    /** Audit / ownership columns that are never used to look rows up (any table). */
    private static final List<String> NOT_LOOKUPS = List.of("created_by", "updated_by", "requested_by", "approved_by",
            "decided_by", "released_by", "sanctioned_by", "verified_by", "user_id", "agent_id", "assigned_agent", "product_id",
            "branch_id", "parent_id", "role_id", "permission_id", "entity_id", "aggregate_id", "trace_id", "reversal_of",
            "noc_document_id", "provider_ref", "approver_id", "analyst_id", "maker_id", "checker_id", "ai_inference_id",
            "provider_template_id");

    /** Specific columns, each with the reason it needs no index of its own. */
    private static final java.util.Map<String, String> EXEMPT = java.util.Map.ofEntries(
            java.util.Map.entry("aud_archive_run.from_id", "a few rows per year; read in id order, never searched by this column"),
            java.util.Map.entry("aud_archive_run.to_id", "a few rows per year; only max(to_id) is read"),
            java.util.Map.entry("doc_document.owner_id", "covered by (owner_type, owner_id); always queried with owner_type"),
            java.util.Map.entry("bat_job_error.item_id", "diagnostics only, read by job_run_id"),
            java.util.Map.entry("event_publication.listener_id", "Spring Modulith internal table"),
            java.util.Map.entry("los_bureau_report.applicant_id", "queried with application_id (indexed)"),
            java.util.Map.entry("los_consent.applicant_id", "queried with application_id (indexed)"),
            java.util.Map.entry("los_existing_obligation.applicant_id", "queried with application_id (indexed)"),
            java.util.Map.entry("los_kyc_verification.applicant_id", "queried with application_id (indexed)"),
            java.util.Map.entry("los_bureau_report.int_log_id", "back-pointer to int_api_log, never queried by"),
            java.util.Map.entry("los_kyc_verification.int_log_id", "back-pointer to int_api_log, never queried by"),
            java.util.Map.entry("los_mandate.int_log_id", "back-pointer to int_api_log, never queried by"),
            java.util.Map.entry("los_bureau_report.reused_from_id", "back-pointer, never queried by"),
            java.util.Map.entry("los_existing_obligation.bureau_report_id", "back-pointer, read by application_id"),
            java.util.Map.entry("los_esign.kfs_id", "back-pointer, read by application_id"),
            java.util.Map.entry("los_esign.signed_document_id", "back-pointer to doc_document"),
            java.util.Map.entry("los_kfs.agreement_doc_id", "back-pointer to doc_document"),
            java.util.Map.entry("los_kfs.kfs_doc_id", "back-pointer to doc_document"),
            java.util.Map.entry("los_kfs.dp_note_doc_id", "back-pointer to doc_document (task 36)"),
            java.util.Map.entry("los_kfs.charges_doc_id", "back-pointer to doc_document (task 36)"),
            java.util.Map.entry("los_kfs.kfs_local_doc_id", "back-pointer to doc_document (task 36)"),
            java.util.Map.entry("los_kfs.sanction_letter_doc_id", "back-pointer to doc_document"),
            java.util.Map.entry("los_sanction.supersedes_id", "history pointer, never queried by"),
            java.util.Map.entry("los_score_result.eligibility_id", "back-pointer, read by application_id"),
            java.util.Map.entry("com_call.customer_id", "calls are read by loan_account_id (indexed)"),
            java.util.Map.entry("com_call.message_id", "back-pointer to the journey message"),
            java.util.Map.entry("com_conversation.customer_id", "read by loan_account_id (indexed) or provider_ref"),
            java.util.Map.entry("prv_notice_ack.application_id", "context only; acknowledgements are read by customer_id"),
            java.util.Map.entry("prv_consent.application_id", "context only; consents are read by customer_id"),
            java.util.Map.entry("prv_request.summary_doc_id", "back-pointer to doc_document"),
            java.util.Map.entry("prv_erasure.request_id", "back-pointer to the erasure request, read by customer_id"),
            java.util.Map.entry("prv_breach.board_report_doc_id", "back-pointer to doc_document"));

    @Autowired JdbcTemplate jdbc;

    @Test
    void everyLookupColumnIsIndexed() {
        List<String> missing = jdbc.queryForList("""
                select c.table_name || '.' || c.column_name
                from information_schema.columns c join information_schema.tables t
                  on t.table_name = c.table_name and t.table_schema = c.table_schema and t.table_type = 'BASE TABLE'
                where c.table_schema = 'public' and c.column_name like '%\\_id' and c.column_name <> 'id'
                  and c.table_name not like 'flyway%'
                  and not exists (
                    select 1 from pg_index i join pg_class tb on tb.oid = i.indrelid
                    join pg_attribute a on a.attrelid = tb.oid and a.attnum = i.indkey[0]
                    where tb.relname = c.table_name and a.attname = c.column_name)
                order by 1""", String.class).stream()
                .filter(col -> NOT_LOOKUPS.stream().noneMatch(n -> col.endsWith("." + n)))
                .filter(col -> !col.startsWith("cfg_")) // small configuration tables, loaded whole
                .filter(col -> !EXEMPT.containsKey(col)).toList();
        assertThat(missing).as("lookup columns without an index (add one, or list the column in NOT_LOOKUPS with a reason)").isEmpty();
    }
}
