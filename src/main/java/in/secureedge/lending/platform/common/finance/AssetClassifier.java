package in.secureedge.lending.platform.common.finance;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * IRACP asset classification (Blueprint 5.1.5, 10.5) - pure and table-driven. Rules come from
 * cfg_asset_class_rule: DPD bands for SMA-0/1/2 and NPA, and NPA-age bands (months since the NPA date) for
 * SUB_STANDARD / DOUBTFUL_1/2/3. LOSS is only ever set manually (identified loss assets).
 *
 * <ul>
 *   <li>Account level: class from its own DPD; an NPA keeps its NPA date and ages.</li>
 *   <li>Borrower level: if any account of the borrower is NPA, every account is NPA from the earliest NPA
 *       date, classified by that date's age.</li>
 *   <li>Upgrade: an NPA borrower returns to STANDARD only when no account has any arrears (all DPD 0) and no
 *       restructured account is still in its monitoring period.</li>
 * </ul>
 */
public final class AssetClassifier {

    private AssetClassifier() {
    }

    /** kind DPD: [from, to] in days; kind NPA_AGE: [from, to) in months (to null = open). */
    public record Rule(String kind, String assetClass, int from, Integer to) {
    }

    /**
     * @param upgradeBlocked restructured account inside its monitoring ("specified") period: an NPA borrower cannot
     *                       be upgraded while any account is blocked, even with no arrears (RBI Prudential Framework)
     */
    public record Account(Long id, int dpd, String currentClass, LocalDate npaDate, boolean upgradeBlocked) {
        public Account(Long id, int dpd, String currentClass, LocalDate npaDate) {
            this(id, dpd, currentClass, npaDate, false);
        }

        boolean isNpa() {
            return isNpaClass(currentClass);
        }
    }

    public record Result(Long id, String assetClass, LocalDate npaDate, boolean upgraded, boolean newlyNpa) {
    }

    public static boolean isNpaClass(String c) {
        return c != null && (c.startsWith("SUB") || c.startsWith("DOUBTFUL") || c.equals("LOSS"));
    }

    public static List<Result> classifyBorrower(Collection<Account> accounts, LocalDate date, List<Rule> rules) {
        Rule npaRule = rules.stream().filter(r -> "DPD".equals(r.kind()) && "NPA".equals(r.assetClass())).findFirst()
                .orElseThrow(() -> new IllegalStateException("No NPA DPD rule configured"));
        boolean anyArrears = accounts.stream().anyMatch(a -> a.dpd() > 0);
        boolean wasNpa = accounts.stream().anyMatch(Account::isNpa);
        boolean crossesNpa = accounts.stream().anyMatch(a -> a.dpd() >= npaRule.from());
        boolean blocked = accounts.stream().anyMatch(Account::upgradeBlocked);
        boolean borrowerNpa = crossesNpa || (wasNpa && (anyArrears || blocked));
        LocalDate npaDate = null;
        if (borrowerNpa) {
            npaDate = accounts.stream().map(Account::npaDate).filter(d -> d != null).min(Comparator.naturalOrder())
                    .orElse(date);
        }
        boolean loss = accounts.stream().anyMatch(a -> "LOSS".equals(a.currentClass()));
        final LocalDate nd = npaDate;
        return accounts.stream().map(a -> {
            String cls;
            if (borrowerNpa) {
                cls = loss ? "LOSS" : npaAgeClass(nd, date, rules);
            } else {
                cls = dpdClass(a.dpd(), rules);
            }
            return new Result(a.id(), cls, borrowerNpa ? nd : null, a.isNpa() && !borrowerNpa, borrowerNpa && !a.isNpa());
        }).toList();
    }

    static String dpdClass(int dpd, List<Rule> rules) {
        if (dpd <= 0) {
            return "STANDARD";
        }
        return rules.stream().filter(r -> "DPD".equals(r.kind()) && !"NPA".equals(r.assetClass()))
                .filter(r -> dpd >= r.from() && (r.to() == null || dpd <= r.to())).map(Rule::assetClass).findFirst()
                .orElse("STANDARD");
    }

    static String npaAgeClass(LocalDate npaDate, LocalDate date, List<Rule> rules) {
        long months = ChronoUnit.MONTHS.between(npaDate, date);
        return rules.stream().filter(r -> "NPA_AGE".equals(r.kind()))
                .filter(r -> months >= r.from() && (r.to() == null || months < r.to())).map(Rule::assetClass)
                .findFirst().orElseThrow(() -> new IllegalStateException("No NPA-age rule covers " + months + " months"));
    }
}
