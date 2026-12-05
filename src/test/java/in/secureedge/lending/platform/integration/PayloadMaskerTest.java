package in.secureedge.lending.platform.integration;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.platform.integration.client.PayloadMasker;
import org.junit.jupiter.api.Test;

class PayloadMaskerTest {

    @Test
    void masksSensitiveKeysPanShapesAndLongNumbers() {
        String out = PayloadMasker.mask("{\"pan\":\"ABCDE1234F\",\"mobile\":\"9876543210\","
                + "\"note\":\"pan ZZZZZ9999Z acct 50100012345678\",\"ifsc\":\"SBIN0001234\"}");
        assertThat(out).doesNotContain("ABCDE1234F", "9876543210", "ZZZZZ9999Z", "50100012345678")
                .contains("XXXXXX234F", "XXXXXX3210", "XXXXXX999Z", "XXXXXXXXXX5678", "SBIN0001234");
    }
}
