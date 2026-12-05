package in.secureedge.lending.platform.accounting.service;

import in.secureedge.lending.platform.accounting.api.AccountingApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class AccountingService implements AccountingApi {

    private final JdbcTemplate jdbc;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void post(String txnRef, Long branchId, LocalDate valueDate, List<Line> lines) {
        BigDecimal dr = sum(lines, "DR");
        BigDecimal cr = sum(lines, "CR");
        if (dr.compareTo(cr) != 0 || dr.signum() <= 0) {
            throw new IllegalStateException("Unbalanced journal " + txnRef + ": DR " + dr + " CR " + cr);
        }
        Map<String, String> codes = jdbc.query("select logical_account, gl_code from acc_gl_code where active",
                (rs, i) -> Map.entry(rs.getString(1), rs.getString(2))).stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        for (Line l : lines) {
            if (l.amount().signum() == 0) {
                continue;
            }
            String gl = codes.get(l.account());
            if (gl == null) {
                throw new IllegalStateException("No GL code mapped for logical account " + l.account());
            }
            jdbc.update("""
                    insert into acc_gl_entry (txn_ref, gl_code, logical_account, branch_id, dr_cr, amount, value_date)
                    values (?, ?, ?, ?, ?, ?, ?)""", txnRef, gl, l.account(), branchId, l.drCr(), l.amount(), valueDate);
        }
    }

    private static BigDecimal sum(List<Line> lines, String side) {
        return lines.stream().filter(l -> side.equals(l.drCr())).map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
