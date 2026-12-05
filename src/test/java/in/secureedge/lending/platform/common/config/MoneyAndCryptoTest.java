package in.secureedge.lending.platform.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.secureedge.lending.platform.common.util.Masking;
import in.secureedge.lending.platform.common.util.PiiCrypto;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MoneyAndCryptoTest {

    private final PiiCrypto crypto = new PiiCrypto(new CryptoProperties(
            "ZGV2LW9ubHktcGlpLWtleS0zMi1ieXRlcy1sb25nISE=", "ZGV2LW9ubHktaGFzaC1rZXktMzItYnl0ZXMtbG9uZyE="));

    @Test
    void moneyAlwaysHasScaleTwoHalfUp() {
        assertThat(Money.of("10.005").amount()).isEqualByComparingTo("10.01");
        assertThat(Money.of("10.004").amount()).isEqualByComparingTo("10.00");
        assertThat(Money.of(new BigDecimal("5")).amount().scale()).isEqualTo(2);
        assertThat(Money.of("1.10").plus(Money.of("2.20"))).isEqualTo(Money.of("3.30"));
    }

    @Test
    void negativeRateRejected() {
        assertThatThrownBy(() -> Rate.of("-1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void encryptionRoundTripsAndIsRandomised() {
        String a = crypto.encrypt("ABCDE1234F");
        String b = crypto.encrypt("ABCDE1234F");
        assertThat(a).isNotEqualTo(b).doesNotContain("ABCDE1234F");
        assertThat(crypto.decrypt(a)).isEqualTo("ABCDE1234F");
    }

    @Test
    void hashIsDeterministicAndCaseInsensitive() {
        assertThat(crypto.hash("abcde1234f ")).isEqualTo(crypto.hash("ABCDE1234F")).hasSize(64);
    }

    @Test
    void maskingKeepsLastFour() {
        assertThat(Masking.last4("ABCDE1234F")).isEqualTo("XXXXXX234F");
        assertThat(Masking.last4("9876543210")).isEqualTo("XXXXXX3210");
        assertThat(Masking.email("ravi@example.com")).isEqualTo("r***@example.com");
    }
}
