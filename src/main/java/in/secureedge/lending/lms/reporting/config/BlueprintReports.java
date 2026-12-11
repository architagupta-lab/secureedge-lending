package in.secureedge.lending.lms.reporting.config;

import in.secureedge.lending.lms.reporting.api.ReportDefinition;
import in.secureedge.lending.lms.reporting.api.ReportDefinition.Table;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The Blueprint 13.2 reports. Reporting is a read model: it is the one module that reads other modules' tables
 * (read-only, set-based SQL; point it at a read replica in production). Branch scope is always applied.
 */
@Configuration
@RequiredArgsConstructor
class BlueprintReports {

    private final JdbcTemplate jdbc;
    private final BusinessDateService businessDate;
    private final CustomerApi customers;
    private final Clock clock;

    @Value("${secureedge.reporting.crilc-threshold:50000000}")
    private BigDecimal crilcThreshold;

    interface Body {
        Table run(Map<String, String> p, Set<Long> branches, UserContext u);
    }

    static ReportDefinition def(String code, String title, String freq, String perm, Set<String> params, Body body) {
        return new ReportDefinition() {
            public String code() { return code; }
            public String title() { return title; }
            public String frequency() { return freq; }
            public String permission() { return perm; }
            public Set<String> parameters() { return params; }
            public Table run(Map<String, String> p, Set<Long> b, UserContext u) { return body.run(p, b, u); }
        };
    }

    // ------------------------------------------------------------------ LOS

    @Bean
    ReportDefinition applicationPipeline() {
        return def("APPLICATION_PIPELINE", "Application pipeline (stage-wise count, TAT, pendency)", "Real-time", "REPORT:MIS",
                Set.of(), (p, b, u) -> table(List.of("status", "applications", "avg_days_in_stage", "over_7_days", "avg_hours_completed_stage"),
                jdbc.query("""
                        select a.status, count(*),
                          round(avg(extract(epoch from (now() - a.stage_entered_at)) / 86400)::numeric, 1),
                          count(*) filter (where a.stage_entered_at < now() - interval '7 days'),
                          (select round(avg(h.stage_duration_seconds) / 3600.0, 1) from los_status_history h
                             where h.from_status = a.status and h.stage_duration_seconds is not null)
                        from los_application a where 1 = 1""" + scope("a", b) + " group by a.status order by a.status",
                        (rs, i) -> row(rs.getString(1), rs.getLong(2), rs.getBigDecimal(3), rs.getLong(4), rs.getBigDecimal(5)))));
    }

    @Bean
    ReportDefinition sanctionRegister() {
        return def("SANCTION_REGISTER", "Sanction / rejection register (reason-wise)", "Daily", "REPORT:MIS", Set.of("from", "to"),
                (p, b, u) -> {
                    List<List<Object>> rows = new ArrayList<>(jdbc.query("""
                            select 'SANCTION', s.created_at::date, a.application_no, s.sanction_no, s.amount, s.roi, s.tenure_months,
                                   s.emi, s.status, null, u.full_name
                            from los_sanction s join los_application a on a.id = s.application_id left join sec_user u on u.id = s.sanctioned_by
                            where (s.created_at at time zone 'Asia/Kolkata')::date between ? and ?""" + scope("a", b) + " order by s.id",
                            (rs, i) -> row(rs.getString(1), rs.getDate(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5),
                                    rs.getBigDecimal(6), rs.getInt(7), rs.getBigDecimal(8), rs.getString(9), null, rs.getString(11)),
                            wallFrom(p), wallTo(p)));
                    rows.addAll(jdbc.query("""
                            select a.updated_at::date, a.application_no, a.requested_amount, a.rejection_reason_code
                            from los_application a where a.status = 'REJECTED'
                              and (a.updated_at at time zone 'Asia/Kolkata')::date between ? and ?"""
                            + scope("a", b) + " order by a.id",
                            (rs, i) -> row("REJECTION", rs.getDate(1), rs.getString(2), null, rs.getBigDecimal(3), null, null, null,
                                    "REJECTED", rs.getString(4), null), wallFrom(p), wallTo(p)));
                    Map<String, Long> reasons = rows.stream().filter(r -> "REJECTION".equals(r.get(0)))
                            .collect(Collectors.groupingBy(r -> String.valueOf(r.get(9)), LinkedHashMap::new, Collectors.counting()));
                    return new Table(List.of("type", "date", "application_no", "sanction_no", "amount", "roi", "tenure", "emi",
                            "status", "rejection_reason", "decided_by"), rows, Map.of("rejectionsByReason", reasons,
                            "sanctions", rows.stream().filter(r -> "SANCTION".equals(r.get(0))).count()));
                });
    }

    @Bean
    ReportDefinition deviationReport() {
        return def("DEVIATION_REPORT", "Deviation report (rule-wise, approver-wise)", "Monthly", "REPORT:MIS", Set.of("from", "to"),
                (p, b, u) -> {
                    var rows = jdbc.query("""
                            select d.rule_code, d.level, count(*), count(*) filter (where d.status = 'APPROVED'),
                                   count(*) filter (where d.status = 'REJECTED')
                            from los_deviation d join los_application a on a.id = d.application_id
                            where d.status in ('APPROVED','REJECTED')
                              and (d.decided_at at time zone 'Asia/Kolkata')::date between ? and ?""" + scope("a", b)
                            + " group by d.rule_code, d.level order by 3 desc",
                            (rs, i) -> row(rs.getString(1), rs.getInt(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)), wallFrom(p), wallTo(p));
                    Map<String, Object> byApprover = new LinkedHashMap<>();
                    jdbc.query("""
                            select u.full_name, count(*) from los_deviation d join sec_user u on u.id = d.decided_by
                            join los_application a on a.id = d.application_id
                            where (d.decided_at at time zone 'Asia/Kolkata')::date between ? and ?""" + scope("a", b)
                            + " group by u.full_name order by 2 desc",
                            (rs) -> { byApprover.put(rs.getString(1), rs.getLong(2)); }, wallFrom(p), wallTo(p));
                    return new Table(List.of("rule_code", "level", "decided", "approved", "rejected"), rows,
                            Map.of("byApprover", byApprover));
                });
    }

    // ------------------------------------------------------------------ LMS

    @Bean
    ReportDefinition disbursalRegister() {
        return def("DISBURSAL_REGISTER", "Disbursal register", "Daily", "REPORT:MIS", Set.of("from", "to"),
                (p, b, u) -> table(List.of("value_date", "loan_no", "branch", "product", "tranche", "amount", "fee", "gst",
                        "net_credited", "mode", "utr"), jdbc.query("""
                        select d.value_date, l.loan_no, br.code, l.product_code, d.tranche_no, d.amount, d.deducted_fee, d.deducted_gst,
                               d.amount - d.deducted_fee - d.deducted_gst, d.mode, d.utr
                        from lms_disbursal d join lms_loan_account l on l.id = d.loan_account_id join mst_branch br on br.id = l.branch_id
                        where d.status = 'SUCCESS' and d.value_date between ? and ?""" + scope("l", b) + " order by d.value_date, d.id",
                        (rs, i) -> row(rs.getDate(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5),
                                rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getString(10),
                                rs.getString(11)), from(p), to(p))));
    }

    @Bean
    ReportDefinition dcb() {
        return def("DCB", "Demand vs collection (DCB)", "Daily / monthly", "REPORT:MIS", Set.of("from", "to"),
                (p, b, u) -> {
                    var t = table(List.of("branch", "instalments", "demand", "collected", "balance", "efficiency_pct"), jdbc.query("""
                            select br.code, count(*), sum(i.principal_due + i.interest_due),
                                   sum(i.principal_paid + i.interest_paid) filter (where not i.settled_by_restructure),
                                   sum(i.principal_due + i.interest_due - i.principal_paid - i.interest_paid)
                            from lms_installment_due i join lms_loan_account l on l.id = i.loan_account_id join mst_branch br on br.id = l.branch_id
                            where i.due_date between ? and ?""" + scope("l", b) + " group by br.code order by br.code",
                            (rs, i) -> {
                                BigDecimal demand = rs.getBigDecimal(3);
                                BigDecimal coll = rs.getBigDecimal(4) == null ? BigDecimal.ZERO : rs.getBigDecimal(4);
                                return row(rs.getString(1), rs.getLong(2), demand, coll, rs.getBigDecimal(5), pct(coll, demand));
                            }, from(p), to(p)));
                    BigDecimal d = sum(t, 2);
                    BigDecimal c = sum(t, 3);
                    return new Table(t.headers(), t.rows(), Map.of("demand", d, "collected", c, "efficiencyPct", pct(c, d)));
                });
    }

    @Bean
    ReportDefinition dpdSma() {
        return def("DPD_SMA", "DPD bucket & SMA report (SMA-0/1/2 list)", "Daily", "REPORT:MIS", Set.of("asOf"),
                (p, b, u) -> {
                    LocalDate d = snapshotDate(asOf(p));
                    var t = table(List.of("loan_no", "branch", "product", "dpd", "bucket", "asset_class", "overdue", "principal_outstanding"),
                            jdbc.query("""
                                    select s.loan_no, br.code, s.product_code, s.dpd, s.bucket, s.asset_class, s.overdue, s.principal_outstanding
                                    from rpt_loan_snapshot s join mst_branch br on br.id = s.branch_id
                                    where s.business_date = ? and s.dpd > 0""" + scope("s", b) + " order by s.dpd desc",
                                    (rs, i) -> row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getString(5),
                                            rs.getString(6), rs.getBigDecimal(7), rs.getBigDecimal(8)), d));
                    Map<String, Long> byBucket = t.rows().stream().collect(Collectors.groupingBy(r -> (String) r.get(4),
                            LinkedHashMap::new, Collectors.counting()));
                    Map<String, Long> sma = t.rows().stream().filter(r -> ((String) r.get(5)).startsWith("SMA"))
                            .collect(Collectors.groupingBy(r -> (String) r.get(5), LinkedHashMap::new, Collectors.counting()));
                    return new Table(t.headers(), t.rows(), Map.of("snapshotDate", d, "byBucket", byBucket, "sma", sma));
                });
    }

    @Bean
    ReportDefinition npaMovement() {
        return def("NPA_MOVEMENT", "NPA movement (opening, additions, upgrades, recoveries, write-offs, closing)", "Monthly",
                "REPORT:MIS", Set.of("from", "to"), (p, b, u) -> {
                    LocalDate start = snapshotDate(from(p).minusDays(1));
                    LocalDate end = snapshotDate(to(p));
                    String npa = "('SUB_STANDARD','DOUBTFUL_1','DOUBTFUL_2','DOUBTFUL_3','LOSS')";
                    Map<String, Object> m = jdbc.queryForMap("""
                            with s0 as (select * from rpt_loan_snapshot where business_date = ?),
                                 s1 as (select * from rpt_loan_snapshot where business_date = ?)
                            select
                              (select count(*) from s0 where asset_class in %1$s %2$s) as opening_n,
                              (select coalesce(sum(principal_outstanding), 0) from s0 where asset_class in %1$s %2$s) as opening_amt,
                              (select count(*) from s1 where asset_class in %1$s and loan_account_id not in
                                 (select loan_account_id from s0 where asset_class in %1$s) %3$s) as add_n,
                              (select coalesce(sum(principal_outstanding), 0) from s1 where asset_class in %1$s and loan_account_id not in
                                 (select loan_account_id from s0 where asset_class in %1$s) %3$s) as add_amt,
                              (select count(*) from s0 where asset_class in %1$s and loan_account_id in
                                 (select loan_account_id from s1 where asset_class not in %1$s and status not in ('WRITTEN_OFF','CLOSED')) %2$s) as up_n,
                              (select count(*) from s1 where asset_class in %1$s %3$s) as closing_n,
                              (select coalesce(sum(principal_outstanding), 0) from s1 where asset_class in %1$s and status <> 'WRITTEN_OFF' %3$s) as closing_amt
                            """.formatted(npa, scope("s0", b), scope("s1", b)), start, end);
                    BigDecimal recoveries = jdbc.queryForObject("""
                            select coalesce(sum(r.amount), 0) from lms_receipt r join lms_loan_account l on l.id = r.loan_account_id
                            where r.status = 'SUCCESS' and r.value_date between ? and ? and (l.npa_date is not null or l.status = 'WRITTEN_OFF')"""
                            + scope("l", b), BigDecimal.class, from(p), to(p));
                    Map<String, Object> wo = jdbc.queryForMap("""
                            select count(*) as n, coalesce(sum(l.written_off_amount), 0) as amt from lms_npa_action a
                            join lms_loan_account l on l.id = a.loan_account_id
                            where a.action = 'WRITE_OFF' and a.status = 'APPROVED' and a.approved_at::date between ? and ?""" + scope("l", b),
                            from(p), to(p));
                    List<List<Object>> rows = List.of(row("Opening NPA", m.get("opening_n"), m.get("opening_amt")),
                            row("Additions", m.get("add_n"), m.get("add_amt")), row("Upgrades", m.get("up_n"), null),
                            row("Recoveries (cash)", null, recoveries), row("Write-offs", wo.get("n"), wo.get("amt")),
                            row("Closing NPA", m.get("closing_n"), m.get("closing_amt")));
                    return new Table(List.of("line", "accounts", "principal"), rows, Map.of("from", start, "to", end));
                });
    }

    @Bean
    ReportDefinition provisioning() {
        return def("PROVISIONING", "Provisioning statement", "Monthly / quarterly", "REPORT:MIS", Set.of("asOf"), (p, b, u) -> {
            LocalDate d = jdbc.queryForObject("select max(as_of_date) from lms_provision where as_of_date <= ?", LocalDate.class, asOf(p));
            var t = table(List.of("asset_class", "loans", "exposure", "secured", "unsecured", "provision"), d == null ? List.of() : jdbc.query("""
                    select p.asset_class, count(*), sum(p.exposure), sum(p.secured_portion), sum(p.unsecured_portion), sum(p.provision)
                    from lms_provision p join lms_loan_account l on l.id = p.loan_account_id
                    where p.as_of_date = ?""" + scope("l", b) + " group by p.asset_class order by 1",
                    (rs, i) -> row(rs.getString(1), rs.getLong(2), rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5),
                            rs.getBigDecimal(6)), d));
            return new Table(t.headers(), t.rows(), Map.of("asOf", String.valueOf(d), "totalProvision", sum(t, 5)));
        });
    }

    @Bean
    ReportDefinition portfolio() {
        return def("PORTFOLIO", "Portfolio outstanding (product, branch, region)", "Daily", "REPORT:MIS", Set.of("asOf"), (p, b, u) -> {
            LocalDate d = snapshotDate(asOf(p));
            var t = table(List.of("region", "branch", "product", "loans", "principal_outstanding", "overdue", "npa_principal"), jdbc.query("""
                    select coalesce(rg.code, br.code), br.code, s.product_code, count(*), sum(s.principal_outstanding), sum(s.overdue),
                           sum(s.principal_outstanding) filter (where s.asset_class in ('SUB_STANDARD','DOUBTFUL_1','DOUBTFUL_2','DOUBTFUL_3','LOSS'))
                    from rpt_loan_snapshot s join mst_branch br on br.id = s.branch_id left join mst_branch rg on rg.id = br.parent_id
                    where s.business_date = ? and s.status not in ('CLOSED','WRITTEN_OFF')""" + scope("s", b)
                    + " group by 1, 2, 3 order by 1, 2, 3",
                    (rs, i) -> row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getBigDecimal(5),
                            rs.getBigDecimal(6), rs.getBigDecimal(7) == null ? BigDecimal.ZERO : rs.getBigDecimal(7)), d));
            return new Table(t.headers(), t.rows(), Map.of("snapshotDate", d, "totalPrincipal", sum(t, 4)));
        });
    }

    @Bean
    ReportDefinition nach() {
        return def("NACH", "NACH presentation & bounce report", "Daily", "REPORT:MIS", Set.of("from", "to"), (p, b, u) -> {
            var t = table(List.of("presentation_date", "presented", "amount", "success", "bounced", "pending", "bounce_rate_pct"), jdbc.query("""
                    select n.presentation_date, count(*), sum(n.amount), count(*) filter (where n.status = 'SUCCESS'),
                           count(*) filter (where n.status = 'BOUNCED'), count(*) filter (where n.status = 'PRESENTED')
                    from lms_nach_presentation n join lms_loan_account l on l.id = n.loan_account_id
                    where n.presentation_date between ? and ?""" + scope("l", b) + " group by 1 order by 1",
                    (rs, i) -> row(rs.getDate(1), rs.getLong(2), rs.getBigDecimal(3), rs.getLong(4), rs.getLong(5), rs.getLong(6),
                            pct(BigDecimal.valueOf(rs.getLong(5)), BigDecimal.valueOf(rs.getLong(4) + rs.getLong(5)))), from(p), to(p)));
            Map<String, Object> reasons = new LinkedHashMap<>();
            jdbc.query("""
                    select coalesce(n.return_reason, '?'), count(*) from lms_nach_presentation n join lms_loan_account l on l.id = n.loan_account_id
                    where n.status = 'BOUNCED' and n.presentation_date between ? and ?""" + scope("l", b) + " group by 1",
                    (rs) -> { reasons.put(rs.getString(1), rs.getLong(2)); }, from(p), to(p));
            return new Table(t.headers(), t.rows(), Map.of("bouncesByReason", reasons));
        });
    }

    @Bean
    ReportDefinition collectionAgents() {
        return def("COLLECTION_AGENT", "Collection agent performance, PTP", "Daily", "REPORT:MIS", Set.of("from", "to"),
                (p, b, u) -> table(List.of("agent", "open_cases", "contacts", "ptp_made", "ptp_kept", "ptp_broken", "collected"), jdbc.query("""
                        select usr.full_name,
                          (select count(*) from lms_collection_case c where c.assigned_agent = usr.id and c.status = 'OPEN'),
                          count(*) filter (where a.type in ('CALL','VISIT')),
                          count(*) filter (where a.type = 'PTP'),
                          count(*) filter (where a.type = 'PTP' and a.ptp_status = 'KEPT'),
                          count(*) filter (where a.type = 'PTP' and a.ptp_status = 'BROKEN'),
                          coalesce(sum(a.amount) filter (where a.type = 'PAYMENT'), 0)
                        from lms_collection_activity a join sec_user usr on usr.id = a.agent_id
                        join lms_collection_case c2 on c2.id = a.case_id join lms_loan_account l on l.id = c2.loan_account_id
                        where (a.at at time zone 'Asia/Kolkata')::date between ? and ?""" + scope("l", b)
                        + " group by usr.id, usr.full_name order by 7 desc",
                        (rs, i) -> row(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6),
                                rs.getBigDecimal(7)), wallFrom(p), wallTo(p))));
    }

    /**
     * CIC monthly submission (Blueprint 11, 12.3). Consumer data in the uniform-format field order (member reference,
     * identity, account, amounts, DPD, asset class, write-off) - map to each CIC's exact layout (CIBIL TUDF etc.) in
     * the bureau adapter once the bank's CIC contracts are in place. Contains PII: REPORT:REGULATORY only.
     */
    @Bean
    ReportDefinition cicFile() {
        return def("CIC_FILE", "CIC bureau file (consumer, monthly)", "Monthly (as per RBI)", "REPORT:REGULATORY", Set.of("asOf"),
                (p, b, u) -> {
                    LocalDate d = snapshotDate(asOf(p));
                    List<Map<String, Object>> loans = jdbc.queryForList("""
                            select s.*, l.customer_id, l.sanctioned_amount, l.written_off_amount, c.closed_on,
                                   (select min(value_date) from lms_disbursal x where x.loan_account_id = l.id and x.status = 'SUCCESS') as opened_on
                            from rpt_loan_snapshot s join lms_loan_account l on l.id = s.loan_account_id
                            left join lms_closure c on c.loan_account_id = l.id
                            where s.business_date = ?""" + scope("s", b) + " order by s.loan_no", d);
                    List<List<Object>> rows = new ArrayList<>();
                    for (Map<String, Object> l : loans) {
                        var cu = customers.findForVerification(((Number) l.get("customer_id")).longValue()).orElseThrow();
                        BigDecimal balance = ((BigDecimal) l.get("principal_outstanding")).add((BigDecimal) l.get("interest_due"))
                                .add((BigDecimal) l.get("charges_due"));
                        rows.add(row(l.get("loan_no"), cu.name(), cu.dob(), cu.pan(), cu.mobile(), l.get("product_code"), "INDIVIDUAL",
                                l.get("opened_on"), l.get("closed_on"), l.get("sanctioned_amount"), balance, l.get("overdue"),
                                l.get("dpd"), l.get("asset_class"), l.get("written_off_amount"), d));
                    }
                    return new Table(List.of("member_reference", "name", "dob", "pan", "mobile", "account_type", "ownership",
                            "date_opened", "date_closed", "sanctioned_amount", "current_balance", "amount_overdue", "dpd",
                            "asset_classification", "written_off_amount", "date_reported"), rows, Map.of("snapshotDate", d,
                            "accounts", rows.size()));
                });
    }

    @Bean
    ReportDefinition crilcSma() {
        return def("CRILC_SMA", "CRILC / SMA reporting data (large exposures)", "As per RBI", "REPORT:REGULATORY", Set.of("asOf"),
                (p, b, u) -> {
                    LocalDate d = snapshotDate(asOf(p));
                    var t = table(List.of("customer_id", "loans", "exposure", "worst_class", "max_dpd"), jdbc.query("""
                            select l.customer_id, count(*), sum(s.principal_outstanding + s.interest_due), max(s.asset_class), max(s.dpd)
                            from rpt_loan_snapshot s join lms_loan_account l on l.id = s.loan_account_id
                            where s.business_date = ? and s.status not in ('CLOSED','WRITTEN_OFF')""" + scope("s", b) + """
                             group by l.customer_id having sum(s.principal_outstanding + s.interest_due) >= ? order by 3 desc""",
                            (rs, i) -> row(rs.getLong(1), rs.getLong(2), rs.getBigDecimal(3), rs.getString(4), rs.getInt(5)), d, crilcThreshold));
                    return new Table(t.headers(), t.rows(), Map.of("threshold", crilcThreshold, "snapshotDate", d));
                });
    }

    @Bean
    ReportDefinition auditActivity() {
        return def("AUDIT_ACTIVITY", "Audit & user activity report", "On demand", "AUDIT:VIEW", Set.of("from", "to", "username"),
                (p, b, u) -> table(List.of("at", "username", "role", "action", "entity", "entity_id", "ip"), jdbc.query("""
                        select at, username, role, action, entity_type, entity_id, ip from aud_audit_log
                        where (at at time zone 'Asia/Kolkata')::date between ? and ? and (cast(? as varchar) = '' or username = ?)
                        union all
                        select at, username, cast(null as varchar), 'LOGIN_' || event, 'SESSION', user_id, ip from aud_login_log
                        where (at at time zone 'Asia/Kolkata')::date between ? and ? and (cast(? as varchar) = '' or username = ?)
                        order by 1 desc limit 50000""",
                        (rs, i) -> row(rs.getTimestamp(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                                rs.getObject(6), rs.getString(7)),
                        wallFrom(p), wallTo(p), p.getOrDefault("username", ""), p.getOrDefault("username", ""),
                        wallFrom(p), wallTo(p), p.getOrDefault("username", ""), p.getOrDefault("username", ""))));
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Two kinds of date filter: value / due dates (loan events) are business dates; real timestamps (sanctions,
     * deviation decisions, audit, agent activity) are filtered by their IST calendar date. Mixing them silently
     * drops rows whenever the business date and the calendar differ (around midnight EOD, holidays, tests).
     */
    private LocalDate from(Map<String, String> p) {
        return p.containsKey("from") ? LocalDate.parse(p.get("from")) : businessDate.today().withDayOfMonth(1);
    }

    private LocalDate to(Map<String, String> p) {
        return p.containsKey("to") ? LocalDate.parse(p.get("to")) : businessDate.today();
    }

    /** Wall-clock ranges (audit, agent activity are real timestamps): default to the current calendar month in IST. */
    private LocalDate wallToday() {
        return clock.instant().atZone(ZoneId.of("Asia/Kolkata")).toLocalDate();
    }

    private LocalDate wallFrom(Map<String, String> p) {
        return p.containsKey("from") ? LocalDate.parse(p.get("from")) : wallToday().withDayOfMonth(1);
    }

    private LocalDate wallTo(Map<String, String> p) {
        return p.containsKey("to") ? LocalDate.parse(p.get("to")) : wallToday();
    }

    private LocalDate asOf(Map<String, String> p) {
        return p.containsKey("asOf") ? LocalDate.parse(p.get("asOf")) : businessDate.today();
    }

    /** Latest snapshot on or before the date (EOD writes one per business date). */
    private LocalDate snapshotDate(LocalDate d) {
        LocalDate s = jdbc.queryForObject("select max(business_date) from rpt_loan_snapshot where business_date <= ?", LocalDate.class, d);
        return s == null ? d : s;
    }

    /** " and alias.branch_id in (...)" for scoped users; ids are numbers, so this is injection-safe. */
    private static String scope(String alias, Set<Long> branches) {
        if (branches == null) {
            return "";
        }
        if (branches.isEmpty()) {
            return " and false";
        }
        return " and " + alias + ".branch_id in (" + branches.stream().map(String::valueOf).collect(Collectors.joining(",")) + ")";
    }

    private static List<Object> row(Object... cells) {
        List<Object> r = new ArrayList<>(cells.length);
        for (Object c : cells) {
            r.add(c);
        }
        return r;
    }

    private static Table table(List<String> headers, List<List<Object>> rows) {
        return new Table(headers, rows, Map.of());
    }

    private static BigDecimal sum(Table t, int col) {
        return t.rows().stream().map(r -> r.get(col) == null ? BigDecimal.ZERO : (BigDecimal) r.get(col)).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal pct(BigDecimal part, BigDecimal whole) {
        return whole == null || whole.signum() == 0 ? BigDecimal.ZERO
                : part.multiply(BigDecimal.valueOf(100)).divide(whole, 2, java.math.RoundingMode.HALF_UP);
    }
}
