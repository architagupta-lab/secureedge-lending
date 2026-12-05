package in.secureedge.lending.platform.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.platform.common.finance.AssetClassifier;
import in.secureedge.lending.platform.common.finance.AssetClassifier.Account;
import in.secureedge.lending.platform.common.finance.AssetClassifier.Rule;
import in.secureedge.lending.platform.common.finance.ProvisionCalculator;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** IRACP classification and provisioning (Blueprint 5.1.5 / 10.5 table; same rules as the seeded config). */
class AssetQualityTest {

    static final List<Rule> RULES = List.of(
            new Rule("DPD", "SMA_0", 1, 30), new Rule("DPD", "SMA_1", 31, 60), new Rule("DPD", "SMA_2", 61, 90),
            new Rule("DPD", "NPA", 91, null),
            new Rule("NPA_AGE", "SUB_STANDARD", 0, 12), new Rule("NPA_AGE", "DOUBTFUL_1", 12, 24),
            new Rule("NPA_AGE", "DOUBTFUL_2", 24, 48), new Rule("NPA_AGE", "DOUBTFUL_3", 48, null));
    static final LocalDate D = LocalDate.of(2028, 6, 30);

    static AssetClassifier.Result one(int dpd, String current, LocalDate npaDate) {
        return AssetClassifier.classifyBorrower(List.of(new Account(1L, dpd, current, npaDate)), D, RULES).get(0);
    }

    @ParameterizedTest(name = "DPD {0} -> {1}")
    @CsvSource({"0, STANDARD", "1, SMA_0", "30, SMA_0", "31, SMA_1", "60, SMA_1", "61, SMA_2", "90, SMA_2",
            "91, SUB_STANDARD"})
    void dpdBands(int dpd, String expected) {
        var r = one(dpd, "STANDARD", null);
        assertThat(r.assetClass()).isEqualTo(expected);
        assertThat(r.newlyNpa()).isEqualTo(dpd > 90);
        assertThat(r.npaDate()).isEqualTo(dpd > 90 ? D : null);
    }

    @ParameterizedTest(name = "NPA since {0} -> {1}")
    @CsvSource({"2027-07-01, SUB_STANDARD", "2027-06-30, DOUBTFUL_1", "2026-07-01, DOUBTFUL_1", "2026-06-30, DOUBTFUL_2",
            "2024-07-01, DOUBTFUL_2", "2024-06-30, DOUBTFUL_3"})
    void npaAgeing(LocalDate npaDate, String expected) {
        // 2027-07-01 -> 11 months; 2027-06-30 -> 12; 2026-07-01 -> 23; 2026-06-30 -> 24; 2024-07-01 -> 47; 2024-06-30 -> 48
        assertThat(one(200, "SUB_STANDARD", npaDate).assetClass()).isEqualTo(expected);
    }

    @Test
    void npaStaysNpaWhileAnyArrearsEvenBelow90Dpd() {
        var r = one(15, "SUB_STANDARD", LocalDate.of(2028, 3, 1));
        assertThat(r.assetClass()).isEqualTo("SUB_STANDARD");
        assertThat(r.upgraded()).isFalse();
    }

    @Test
    void upgradeOnlyWhenAllArrearsCleared() {
        var r = one(0, "SUB_STANDARD", LocalDate.of(2028, 3, 1));
        assertThat(r.assetClass()).isEqualTo("STANDARD");
        assertThat(r.upgraded()).isTrue();
        assertThat(r.npaDate()).isNull();
    }

    @Test
    void restructuredAccountCannotUpgradeDuringMonitoringEvenWithoutArrears() {
        var blocked = AssetClassifier.classifyBorrower(List.of(new Account(1L, 0, "SUB_STANDARD", D.minusMonths(3), true)), D, RULES);
        assertThat(blocked.get(0).assetClass()).isEqualTo("SUB_STANDARD");
        assertThat(blocked.get(0).upgraded()).isFalse();
        var after = AssetClassifier.classifyBorrower(List.of(new Account(1L, 0, "SUB_STANDARD", D.minusMonths(15), false)), D, RULES);
        assertThat(after.get(0).assetClass()).as("monitoring over, no arrears").isEqualTo("STANDARD");
    }

    @Test
    void borrowerLevelWorstClassAndEarliestNpaDate() {
        var rs = AssetClassifier.classifyBorrower(List.of(
                new Account(1L, 95, "SMA_2", null),                               // crosses 90 today
                new Account(2L, 0, "STANDARD", null),                             // current, but same borrower
                new Account(3L, 200, "SUB_STANDARD", LocalDate.of(2027, 5, 31))), // NPA 13 months ago
                D, RULES);
        assertThat(rs).allSatisfy(r -> {
            assertThat(r.assetClass()).isEqualTo("DOUBTFUL_1");
            assertThat(r.npaDate()).isEqualTo(LocalDate.of(2027, 5, 31));
        });
        assertThat(rs.get(1).newlyNpa()).isTrue();
        // a clean account of an NPA borrower does not upgrade the borrower while another has arrears
        var stay = AssetClassifier.classifyBorrower(List.of(new Account(1L, 0, "SUB_STANDARD", D.minusMonths(2)),
                new Account(2L, 5, "SUB_STANDARD", D.minusMonths(2))), D, RULES);
        assertThat(stay).allSatisfy(r -> assertThat(r.assetClass()).isEqualTo("SUB_STANDARD"));
    }

    @ParameterizedTest(name = "{0} exposure {1}, security {2} -> {5}")
    @CsvSource(nullValues = "NULL", value = {
            // class, exposure, security, securedRate, unsecuredRate, expected provision (hand-computed)
            "STANDARD, 300000, NULL, 0.40, 0.40, 1200.00",          // 0.4% of 3L
            "SUB_STANDARD, 292982, NULL, 15, 25, 73245.50",         // unsecured: 25% of 2,92,982
            "SUB_STANDARD, 150000, 200000, 15, 25, 22500.00",       // fully secured: 15%
            "DOUBTFUL_1, 800000, 500000, 25, 100, 425000.00",       // 25% of 5L + 100% of 3L
            "DOUBTFUL_2, 800000, 500000, 40, 100, 500000.00",       // 40% of 5L + 100% of 3L
            "DOUBTFUL_3, 800000, 500000, 100, 100, 800000.00"})
    void provisioning(String cls, String exposure, String security, String sr, String ur, String expected) {
        var p = ProvisionCalculator.provision(new BigDecimal(exposure), security == null ? null : new BigDecimal(security),
                new BigDecimal(sr), new BigDecimal(ur));
        assertThat(p.provision()).isEqualByComparingTo(expected);
    }
}
