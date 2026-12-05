package in.secureedge.lending.lms.reporting.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.lms.reporting.api.ReportDefinition;
import in.secureedge.lending.lms.reporting.api.ReportDefinition.Table;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.document.api.DocumentApi;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Report framework: catalogue, synchronous preview (small reports / API), async request -> CSV in the encrypted
 * document store -> audited download (Blueprint 12.2 "reports & downloads audited", 13.2 "heavy reports async").
 */
@Service
public class ReportService {

    private static final Logger log = LoggerFactory.getLogger(ReportService.class);

    private final Map<String, ReportDefinition> reports;
    private final JdbcTemplate jdbc;
    private final DocumentApi documents;
    private final DataScopeService dataScope;
    private final AuditApi audit;
    private final ObjectMapper json;

    ReportService(List<ReportDefinition> defs, JdbcTemplate jdbc, DocumentApi documents, DataScopeService dataScope,
            AuditApi audit, ObjectMapper json) {
        this.reports = defs.stream().collect(Collectors.toMap(ReportDefinition::code, Function.identity(), (a, b) -> a,
                LinkedHashMap::new));
        this.jdbc = jdbc;
        this.documents = documents;
        this.dataScope = dataScope;
        this.audit = audit;
        this.json = json;
    }

    public List<Map<String, Object>> catalogue(UserContext user) {
        return reports.values().stream().filter(r -> user.hasPermission(r.permission()))
                .map(r -> Map.<String, Object>of("code", r.code(), "title", r.title(), "frequency", r.frequency(),
                        "parameters", r.parameters()))
                .toList();
    }

    /**
     * Synchronous run (small reports, dashboards, tests). Read-write on purpose: it writes the audit record, and
     * PostgreSQL refuses nextval() in a read-only transaction (hidden in tests by Hibernate's pooled ids).
     */
    @Transactional
    public Table run(String code, Map<String, String> params, UserContext user) {
        ReportDefinition r = definition(code, user);
        Table t = r.run(params, dataScope.accessibleBranchIds(user).orElse(null), user);
        audit.record("REPORT", null, "VIEW_" + code, null, Map.of("params", params, "rows", t.rows().size()));
        return t;
    }

    @Transactional
    public Long request(String code, Map<String, String> params, UserContext user) {
        definition(code, user);
        Long id = jdbc.queryForObject("""
                insert into rpt_report_request (report_code, params, status, requested_by, requested_at)
                values (?, ?::jsonb, 'QUEUED', ?, now()) returning id""", Long.class, code, write(params), user.userId());
        audit.record("REPORT", id, "REQUEST_" + code, null, Map.of("params", params));
        return id;
    }

    /** Executes a queued request (async in production; called directly by tests and the month-end job). */
    @Async
    public void executeAsync(Long requestId, UserContext user) {
        execute(requestId, user);
    }

    public void execute(Long requestId, UserContext user) {
        Map<String, Object> req = jdbc.queryForMap("select * from rpt_report_request where id = ?", requestId);
        String code = (String) req.get("report_code");
        jdbc.update("update rpt_report_request set status = 'RUNNING' where id = ?", requestId);
        try {
            @SuppressWarnings("unchecked")
            Map<String, String> params = json.readValue(req.get("params").toString(), Map.class);
            Table t = reports.get(code).run(params, dataScope.accessibleBranchIds(user).orElse(null), user);
            byte[] csv = Csv.of(t);
            var doc = documents.storeGeneratedFile("REPORT", requestId, "REPORT", code + "-" + requestId + ".csv",
                    "text/csv", csv);
            jdbc.update("update rpt_report_request set status = 'READY', document_id = ?, row_count = ?, summary = ?::jsonb, "
                    + "finished_at = now() where id = ?", doc.id(), t.rows().size(), write(t.summary()), requestId);
        } catch (Exception e) {
            log.error("Report {} #{} failed", code, requestId, e);
            jdbc.update("update rpt_report_request set status = 'FAILED', error = ?, finished_at = now() where id = ?",
                    e.getClass().getSimpleName() + ": " + e.getMessage(), requestId);
        }
    }

    /** The user's own requests plus system-generated files (e.g. month-end CIC) they are allowed to see. */
    public List<Map<String, Object>> myRequests(UserContext user) {
        return jdbc.queryForList("""
                select id, report_code, params::text as params, status, row_count, summary::text as summary, requested_at, finished_at,
                       error, requested_by = 0 as system_generated
                from rpt_report_request where requested_by = ? or requested_by = 0 order by id desc limit 100""", user.userId())
                .stream().filter(r -> !Boolean.TRUE.equals(r.get("system_generated"))
                        || user.hasPermission(reports.get((String) r.get("report_code")).permission())).toList();
    }

    /** Download (requester, or anyone allowed to run a system file's report; audited with what was exported). */
    @Transactional
    public DocumentApi.DocumentContent download(Long requestId, UserContext user) {
        Map<String, Object> r = jdbc.queryForList("select * from rpt_report_request where id = ?", requestId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("RPT-404", "Report not found"));
        long requester = ((Number) r.get("requested_by")).longValue();
        boolean systemFile = requester == 0 && user.hasPermission(reports.get((String) r.get("report_code")).permission());
        if (!systemFile && !user.userId().equals(requester)) {
            throw new NotFoundException("RPT-404", "Report not found");
        }
        if (!"READY".equals(r.get("status"))) {
            throw new BusinessException("RPT-102", "Report is " + r.get("status"));
        }
        audit.record("REPORT", requestId, "DOWNLOAD_" + r.get("report_code"), null,
                Map.of("rows", r.get("row_count"), "params", r.get("params").toString()));
        return documents.open(((Number) r.get("document_id")).longValue());
    }

    private ReportDefinition definition(String code, UserContext user) {
        ReportDefinition r = reports.get(code);
        if (r == null) {
            throw new NotFoundException("RPT-404", "Unknown report " + code);
        }
        if (!user.hasPermission(r.permission())) {
            throw new AccessDeniedBusinessException("RPT-101", "Not allowed to run " + r.title());
        }
        return r;
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o == null ? Map.of() : o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** RFC 4180 CSV with UTF-8 BOM (opens correctly in Excel with the rupee sign and Indian names). */
    static final class Csv {
        private Csv() {
        }

        static byte[] of(Table t) {
            StringBuilder sb = new StringBuilder("﻿");
            line(sb, t.headers());
            t.rows().forEach(r -> line(sb, r));
            return sb.toString().getBytes(StandardCharsets.UTF_8);
        }

        private static void line(StringBuilder sb, List<?> cells) {
            for (int i = 0; i < cells.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                Object c = cells.get(i);
                String v = c == null ? "" : c.toString();
                // formula injection guard: a leading = + - @ is neutralised for spreadsheet safety
                if (!v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0 && !(c instanceof Number)) {
                    v = "'" + v;
                }
                if (v.contains(",") || v.contains("\"") || v.contains("\n")) {
                    v = '"' + v.replace("\"", "\"\"") + '"';
                }
                sb.append(v);
            }
            sb.append("\r\n");
        }
    }
}
