package in.secureedge.lending.lms.collection.service;

import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.lms.repayment.api.RepaymentApi;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.communication.api.CollectionDisputeRaised;
import in.secureedge.lending.platform.communication.api.CommunicationApi;
import in.secureedge.lending.platform.communication.api.HumanContactRequested;
import in.secureedge.lending.platform.communication.api.PromiseToPayCaptured;
import in.secureedge.lending.platform.security.api.DataScopeService;
import in.secureedge.lending.platform.user.api.AuthenticatedUser;
import in.secureedge.lending.platform.user.api.UserApi;
import in.secureedge.lending.platform.workflow.api.TaskApi;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Collection cases, allocation, activities, PTP, reminders and guardrails. */
@Service
@RequiredArgsConstructor
public class CollectionService implements EodJob {

    private static final String AUDIT = "LMS_COLLECTION";
    private static final Set<String> CONTACT_TYPES = Set.of("CALL", "VISIT");

    private final JdbcTemplate jdbc;
    private final LoanAccountApi loans;
    private final RepaymentApi repayment;
    private final UserApi users;
    private final MastersApi masters;
    private final CustomerApi customers;
    private final CommunicationApi communication;
    private final TaskApi tasks;
    private final DataScopeService dataScope;
    private final AuditApi audit;
    private final in.secureedge.lending.platform.batch.api.BusinessDateService businessDate;
    private final Clock clock;

    @Value("${secureedge.collection.window-start:08:00}")
    private LocalTime windowStart;

    @Value("${secureedge.collection.window-end:19:00}")
    private LocalTime windowEnd;

    // ------------------------------------------------------------------ EOD #8 CollectionAllocationJob

    @Override
    public int order() {
        return 80;
    }

    @Override
    public String name() {
        return "CollectionAllocationJob";
    }

    @Override
    public List<Long> items(LocalDate d) {
        return jdbc.queryForList("""
                select id from lms_loan_account where (dpd > 0 and status in ('ACTIVE','OVERDUE','NPA','RESTRUCTURED'))
                  or status = 'WRITTEN_OFF'
                union select loan_account_id from lms_collection_case where status = 'OPEN'""", Long.class);
    }

    /** Opens / re-buckets / closes the loan's case and settles promises due. Idempotent per day. */
    @Override
    @Transactional
    public void process(Long loanId, LocalDate date) {
        LoanView l = loans.find(loanId).orElseThrow();
        Map<String, Object> c = openCase(loanId);
        // technical write-off: recovery continues (legal channel) although the ledger balance is zero
        boolean overdue = (l.dpd() > 0 && Set.of("ACTIVE", "OVERDUE", "NPA", "RESTRUCTURED").contains(l.status()))
                || "WRITTEN_OFF".equals(l.status());
        if (!overdue) {
            if (c != null) {
                String reason = "CLOSED".equals(l.status()) ? "LOAN_CLOSED" : "PAID";
                jdbc.update("update lms_collection_case set status = 'CLOSED', closed_on = ?, close_reason = ? where id = ?",
                        date, reason, c.get("id"));
                settlePromises((Long) c.get("id"), loanId, date, true);
                audit.record(AUDIT, (Long) c.get("id"), "CASE_CLOSED", null, Map.of("reason", reason));
            }
            return;
        }
        Map<String, Object> strategy = jdbc.queryForMap("""
                select bucket, channel, reminder_template from cfg_collection_strategy
                where ? between from_dpd and to_dpd and active""", l.dpd());
        String channel = (String) strategy.get("channel");
        if (c == null) {
            Long agent = allocate(l.branchId());
            Long id = jdbc.queryForObject("""
                    insert into lms_collection_case (loan_account_id, opened_on, status, bucket, channel, assigned_agent,
                      assigned_on, reminder_pending) values (?, ?, 'OPEN', ?, ?, ?, ?, ?) returning id""", Long.class,
                    loanId, date, strategy.get("bucket"), channel, agent, date, strategy.get("reminder_template") != null);
            audit.record(AUDIT, id, "CASE_OPENED", null, Map.of("loanNo", l.loanNo(), "dpd", l.dpd(),
                    "agent", String.valueOf(agent)));
        } else {
            if (!channel.equals(c.get("channel"))) {
                jdbc.update("update lms_collection_case set channel = ? where id = ?", channel, c.get("id"));
                activity((Long) c.get("id"), null, "ESCALATION", channel, "Bucket " + strategy.get("bucket") + " at DPD " + l.dpd(),
                        null, null);
                if ("LEGAL".equals(channel)) {
                    tasks.open("LMS_COLLECTION", (Long) c.get("id"), l.loanNo(), "LEGAL_REVIEW", "COLLECTION_MANAGER", null,
                            l.branchId(), "DPD " + l.dpd() + ": review for SARFAESI / legal notice");
                }
            }
            // typed boolean, not "? is not null": an untyped NULL parameter (90+ bucket has no template) is a SQL error
            boolean remind = strategy.get("reminder_template") != null;
            jdbc.update("""
                    update lms_collection_case set bucket = ?, reminder_pending = reminder_pending or
                      (? and (last_reminder_on is null or last_reminder_on <= ?)) where id = ?""",
                    strategy.get("bucket"), remind, date.minusDays(7), c.get("id"));
            settlePromises((Long) c.get("id"), loanId, date, false);
        }
    }

    /** Active agents and the branches each covers; agents do not change during EOD, so this is refreshed per minute. */
    private record AgentPool(java.time.Instant loadedAt, List<AuthenticatedUser> agents, Map<Long, Set<Long>> coverage,
            Map<Long, java.util.concurrent.atomic.AtomicLong> openCases) {
    }

    private volatile AgentPool pool;

    private AgentPool agentPool() {
        AgentPool p = pool;
        java.time.Instant now = clock.instant();
        if (p == null || p.loadedAt().isBefore(now.minusSeconds(60))) {
            List<AuthenticatedUser> agents = users.activeUsersWithRole("COLLECTION_AGENT");
            Map<Long, Set<Long>> coverage = new java.util.HashMap<>();
            Map<Long, java.util.concurrent.atomic.AtomicLong> open = new java.util.concurrent.ConcurrentHashMap<>();
            for (AuthenticatedUser a : agents) {
                coverage.put(a.id(), masters.branchSubtree(a.branchId()));
                open.put(a.id(), new java.util.concurrent.atomic.AtomicLong());
            }
            jdbc.query("select assigned_agent, count(*) from lms_collection_case where status = 'OPEN' and assigned_agent is not null group by 1",
                    (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                        var c = open.get(rs.getLong(1));
                        if (c != null) {
                            c.set(rs.getLong(2));
                        }
                    });
            p = new AgentPool(now, agents, coverage, open);
            pool = p;
        }
        return p;
    }

    /**
     * Least-loaded active collection agent whose branch subtree covers the loan's branch (ties: lowest id). Loads are
     * counted once per pool refresh (every minute) and incremented in memory on each assignment - no per-case query,
     * which made EOD allocation quadratic in open cases (EOD runs on one node, so the in-memory count is authoritative
     * between refreshes; closures and reassignments are picked up at the next refresh).
     */
    private Long allocate(Long loanBranchId) {
        AgentPool p = agentPool();
        Long best = null;
        long bestLoad = Long.MAX_VALUE;
        for (AuthenticatedUser a : p.agents()) {
            if (!p.coverage().get(a.id()).contains(loanBranchId)) {
                continue;
            }
            long load = p.openCases().get(a.id()).get();
            if (load < bestLoad || (load == bestLoad && a.id() < best)) {
                best = a.id();
                bestLoad = load;
            }
        }
        if (best != null) {
            p.openCases().get(best).incrementAndGet();
        }
        return best;
    }

    /** PTPs due on or before this EOD date (or the case is closing): KEPT when receipts since the promise cover it. */
    private void settlePromises(Long caseId, Long loanId, LocalDate date, boolean closing) {
        for (Map<String, Object> p : jdbc.queryForList("""
                select id, ptp_date, ptp_amount, at as promised_at from lms_collection_activity
                where case_id = ? and type = 'PTP' and ptp_status = 'OPEN'""", caseId)) {
            LocalDate ptpDate = ((java.sql.Date) p.get("ptp_date")).toLocalDate();
            // EOD runs at the close of the business day: the promised day is over when date == ptpDate
            if (!closing && ptpDate.isAfter(date)) {
                continue;
            }
            BigDecimal paid = jdbc.queryForObject("""
                    select coalesce(sum(amount), 0) from lms_receipt where loan_account_id = ? and status = 'SUCCESS'
                    and created_at >= ? and value_date <= ?""", BigDecimal.class, loanId, p.get("promised_at"), ptpDate);
            String status = paid.compareTo((BigDecimal) p.get("ptp_amount")) >= 0 || closing ? "KEPT" : "BROKEN";
            jdbc.update("update lms_collection_activity set ptp_status = ? where id = ?", status, p.get("id"));
            if ("BROKEN".equals(status)) {
                // Blueprint 16.4 DPD 1-30: tele-caller follow-up for broken promises
                communication.onEvent(CommunicationApi.Trigger.PTP_BROKEN, loans.communicationFacts(loanId, date),
                        "PTP-" + p.get("id"));
            }
        }
    }

    // ------------------------------------------------------------------ agent / manager actions

    @Transactional
    public Map<String, Object> recordActivity(Long caseId, String type, String outcome, String remarks, LocalDate ptpDate,
            BigDecimal ptpAmount, UserContext user) {
        Map<String, Object> c = caseFor(caseId, user, true);
        if (CONTACT_TYPES.contains(type) || "PTP".equals(type)) {
            requireWindow();
            long today = jdbc.queryForObject("""
                    select count(*) from lms_collection_activity where case_id = ? and type in ('CALL','VISIT')
                    and (at at time zone 'Asia/Kolkata')::date = ?""", Long.class, caseId, nowIst().toLocalDate());
            int cap = jdbc.queryForObject("select max_contacts_per_day from cfg_collection_strategy where bucket = ?",
                    Integer.class, c.get("bucket"));
            if (CONTACT_TYPES.contains(type) && today >= cap) {
                throw new BusinessException("COL-102", "Daily contact limit (" + cap + ") reached for this borrower");
            }
        }
        if ("PTP".equals(type) && (ptpDate == null || ptpAmount == null || ptpAmount.signum() <= 0)) {
            throw new BusinessException("COL-103", "A promise needs a date and an amount");
        }
        activity(caseId, user.userId(), type, outcome, remarks, ptpDate, ptpAmount);
        if ("CALL".equals(type)) {
            Long loanId = (Long) c.get("loan_account_id");
            communication.recordHumanCall(new CommunicationApi.HumanCall(loanId, loans.find(loanId).orElseThrow().customerId(),
                    user.userId(), outcome, null, null, null));
        }
        return caseView(caseId, user);
    }

    @Transactional
    public Map<String, Object> reassign(Long caseId, Long agentId, UserContext user) {
        Map<String, Object> c = caseFor(caseId, user, false);
        AuthenticatedUser a = users.activeUsersWithRole("COLLECTION_AGENT").stream().filter(x -> x.id().equals(agentId))
                .findFirst().orElseThrow(() -> new BusinessException("COL-104", "Not an active collection agent"));
        LoanView l = loans.find((Long) c.get("loan_account_id")).orElseThrow();
        if (!masters.branchSubtree(a.branchId()).contains(l.branchId())) {
            throw new BusinessException("COL-105", "Agent's branch does not cover this loan");
        }
        jdbc.update("update lms_collection_case set assigned_agent = ?, assigned_on = current_date where id = ?", agentId, caseId);
        audit.record(AUDIT, caseId, "REASSIGNED", Map.of("agent", String.valueOf(c.get("assigned_agent"))),
                Map.of("agent", agentId));
        return caseView(caseId, user);
    }

    /** Field collection on an allocated case (receipt through the standard appropriation). */
    @Transactional
    public Map<String, Object> fieldReceipt(Long caseId, BigDecimal amount, String mode, String ref, String key, UserContext user) {
        Map<String, Object> c = caseFor(caseId, user, true);
        requireWindow();
        var r = repayment.receive((Long) c.get("loan_account_id"), amount, mode, null, ref, key, UserContext.system());
        activity(caseId, user.userId(), "PAYMENT", "COLLECTED", "Receipt " + r.receiptNo() + " for " + amount, null, null);
        jdbc.update("update lms_collection_activity set amount = ? where id = (select max(id) from lms_collection_activity where case_id = ?)",
                amount, caseId);
        return Map.of("receiptNo", r.receiptNo(), "replay", r.replay());
    }

    /**
     * Sends due journey messages now. Reminder / recovery messages are owned by the communication layer since 0.19
     * (frequency caps, dispute pause, grievance officer, 08:00-19:00); this endpoint remains for collection managers.
     */
    public int dispatchReminders() {
        return communication.dispatchDue();
    }

    // ------------------------------------------------------------------ communication events (Blueprint 16.4)

    /** Promise captured by the voice / WhatsApp bot: recorded on the case like an agent's PTP and settled the same way. */
    @EventListener
    @Transactional
    public void onPromise(PromiseToPayCaptured e) {
        Long caseId = ensureCase(e.loanId());
        if (caseId == null) {
            return;
        }
        activity(caseId, null, "PTP", "PROMISED_" + e.channel(), e.callId() == null ? "Captured by the " + e.channel() + " bot"
                : "Captured on bot call " + e.callId(), e.ptpDate(), e.amount());
    }

    /** "Talk to a human", ASSIST-mode voice bot, broken promise or wrong number: a call-back task for a person. */
    @EventListener
    @Transactional
    public void onHumanContact(HumanContactRequested e) {
        if (e.loanId() == null) {
            return; // unmatched number: the bot already told the customer to contact the branch
        }
        LoanView l = loans.find(e.loanId()).orElseThrow();
        Map<String, Object> c = openCase(l.id());
        if (c != null) {
            activity((Long) c.get("id"), null, "CALLBACK", "REQUESTED_" + e.channel(), e.reason(), null, null);
        }
        tasks.open("LMS_LOAN_CALLBACK", l.id(), l.loanNo(), "CUSTOMER_CALLBACK", c != null ? "COLLECTION_MANAGER" : "OPERATIONS",
                null, l.branchId(), e.reason() + " (" + e.channel() + ") - call between 08:00 and 19:00");
    }

    /** Dispute / complaint: automated collection is paused by the communication layer; a manager reviews it. */
    @EventListener
    @Transactional
    public void onDispute(CollectionDisputeRaised e) {
        LoanView l = loans.find(e.loanId()).orElseThrow();
        Map<String, Object> c = openCase(l.id());
        if (c != null) {
            activity((Long) c.get("id"), null, "DISPUTE", e.reason(), e.remarks(), null, null);
        }
        tasks.open("LMS_LOAN_DISPUTE", l.id(), l.loanNo(), "DISPUTE_REVIEW", c != null ? "COLLECTION_MANAGER" : "OPERATIONS", null,
                l.branchId(), e.reason() + ": automated reminders paused until resolved (pause " + e.pauseId() + ")");
    }

    /** Open case of the loan, opening one in the 1-30 bucket if a promise arrives before the EOD that would open it. */
    private Long ensureCase(Long loanId) {
        Map<String, Object> c = openCase(loanId);
        if (c != null) {
            return (Long) c.get("id");
        }
        LoanView l = loans.find(loanId).orElseThrow();
        if (!Set.of("ACTIVE", "OVERDUE", "NPA", "RESTRUCTURED", "WRITTEN_OFF").contains(l.status())) {
            return null;
        }
        Map<String, Object> strategy = jdbc.queryForMap("""
                select bucket, channel from cfg_collection_strategy where ? between from_dpd and to_dpd and active""",
                Math.max(1, l.dpd()));
        Long id = jdbc.queryForObject("""
                insert into lms_collection_case (loan_account_id, opened_on, status, bucket, channel, assigned_agent, assigned_on)
                values (?, ?, 'OPEN', ?, ?, ?, ?) returning id""", Long.class, loanId, businessDate.today(), strategy.get("bucket"),
                strategy.get("channel"), allocate(l.branchId()), businessDate.today());
        audit.record(AUDIT, id, "CASE_OPENED", null, Map.of("loanNo", l.loanNo(), "dpd", l.dpd(), "source", "BOT_PROMISE"));
        return id;
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public List<Map<String, Object>> myCases(UserContext user) {
        return jdbc.queryForList(LIST_SQL + " where c.status = 'OPEN' and c.assigned_agent = ? order by l.dpd desc", user.userId());
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> cases(String status, String bucket, Long agentId, UserContext user) {
        var scope = dataScope.accessibleBranchIds(user);
        return jdbc.queryForList(LIST_SQL + " where c.status = coalesce(?, c.status) and c.bucket = coalesce(?, c.bucket)"
                + " and (?::bigint is null or c.assigned_agent = ?) order by l.dpd desc limit 500",
                status, bucket, agentId, agentId).stream()
                .filter(r -> scope.isEmpty() || scope.get().contains(((Number) r.get("branch_id")).longValue())).toList();
    }

    /** Case detail; the borrower's mobile is revealed only to the assigned agent / managers and audited. */
    @Transactional
    public Map<String, Object> caseView(Long caseId, UserContext user) {
        Map<String, Object> c = caseFor(caseId, user, user.hasRole("COLLECTION_AGENT") && !user.hasPermission("LMS_COLLECTION:MANAGE"));
        LoanView l = loans.find((Long) c.get("loan_account_id")).orElseThrow();
        var cust = customers.findForVerification(l.customerId()).orElseThrow();
        audit.record(AUDIT, caseId, "CONTACT_VIEWED", null, Map.of("loanNo", l.loanNo()));
        Map<String, Object> out = new LinkedHashMap<>(c);
        out.put("loanNo", l.loanNo());
        out.put("dpd", l.dpd());
        out.put("assetClass", l.assetClass());
        out.put("emi", l.emi());
        out.put("balances", loans.balances(l.id()));
        out.put("openDues", loans.openDues(l.id()));
        out.put("borrowerName", cust.name());
        out.put("borrowerMobile", cust.mobile());
        out.put("agentName", c.get("assigned_agent") == null ? null
                : users.displayNames(Set.of((Long) c.get("assigned_agent"))).get(c.get("assigned_agent")));
        out.put("activities", jdbc.queryForList("""
                select id, type, outcome, remarks, ptp_date, ptp_amount, ptp_status, agent_id, at from lms_collection_activity
                where case_id = ? order by id desc""", caseId));
        out.put("windowOpen", inWindow());
        return out;
    }

    /** Agents a manager can assign within their branch scope. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> agents(UserContext user) {
        var scope = dataScope.accessibleBranchIds(user);
        return users.activeUsersWithRole("COLLECTION_AGENT").stream()
                .filter(a -> scope.isEmpty() || scope.get().contains(a.branchId()))
                .map(a -> Map.<String, Object>of("id", a.id(), "name", a.fullName(), "openCases", jdbc.queryForObject(
                        "select count(*) from lms_collection_case where assigned_agent = ? and status = 'OPEN'", Long.class, a.id())))
                .toList();
    }

    // ------------------------------------------------------------------ internals

    private static final String LIST_SQL = """
            select c.id, c.loan_account_id, l.loan_no, l.branch_id, c.status, c.bucket, c.channel, c.assigned_agent,
                   c.opened_on, l.dpd, l.asset_class,
                   (select count(*) from lms_collection_activity a where a.case_id = c.id and a.type = 'PTP' and a.ptp_status = 'BROKEN') as broken_ptps
            from lms_collection_case c join lms_loan_account l on l.id = c.loan_account_id""";

    private Map<String, Object> caseFor(Long caseId, UserContext user, boolean agentOnlyOwn) {
        Map<String, Object> c = jdbc.queryForList("select * from lms_collection_case where id = ?", caseId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("COL-404", "Case not found"));
        Long assigned = c.get("assigned_agent") == null ? null : ((Number) c.get("assigned_agent")).longValue();
        if (agentOnlyOwn && !Objects.equals(assigned, user.userId())) {
            throw new NotFoundException("COL-404", "Case not found"); // agents see allocated cases only
        }
        LoanView l = loans.find((Long) c.get("loan_account_id")).orElseThrow();
        if (!agentOnlyOwn && !dataScope.canAccessBranch(user, l.branchId())) {
            throw new NotFoundException("COL-404", "Case not found");
        }
        return c;
    }

    private Map<String, Object> openCase(Long loanId) {
        return jdbc.queryForList("select * from lms_collection_case where loan_account_id = ? and status = 'OPEN'", loanId)
                .stream().findFirst().orElse(null);
    }

    private void activity(Long caseId, Long agent, String type, String outcome, String remarks, LocalDate ptpDate,
            BigDecimal ptpAmount) {
        jdbc.update("""
                insert into lms_collection_activity (case_id, agent_id, type, outcome, remarks, ptp_date, ptp_amount, ptp_status, at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)""", caseId, agent, type, outcome, remarks, ptpDate, ptpAmount,
                "PTP".equals(type) ? "OPEN" : null,
                // same clock as the 08:00-19:00 window and the daily cap, so they always agree
                java.sql.Timestamp.from(clock.instant()));
        audit.record(AUDIT, caseId, "ACTIVITY_" + type, null, Map.of("outcome", String.valueOf(outcome)));
    }

    private ZonedDateTime nowIst() {
        return ZonedDateTime.now(clock).withZoneSameInstant(java.time.ZoneId.of("Asia/Kolkata"));
    }

    private boolean inWindow() {
        LocalTime t = nowIst().toLocalTime();
        return !t.isBefore(windowStart) && t.isBefore(windowEnd);
    }

    private void requireWindow() {
        if (!inWindow()) {
            throw new BusinessException("COL-101", "Recovery contact is allowed only between " + windowStart + " and "
                    + windowEnd + " IST (RBI recovery conduct)");
        }
    }
}
