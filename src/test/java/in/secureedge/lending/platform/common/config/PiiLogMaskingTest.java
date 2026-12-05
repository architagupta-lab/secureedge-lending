package in.secureedge.lending.platform.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import in.secureedge.lending.platform.common.logging.MaskingJsonLayout;
import in.secureedge.lending.platform.common.logging.PiiLogMasker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;

/** PII never reaches the logs (Blueprint 7.4 / 12): masker rules, the live Logback config, and the JSON layout. */
class PiiLogMaskingTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "PAN ABCDE1234F verified          | PAN ******234F verified",
            "aadhaar 2345 6789 0123 sent      | aadhaar ********0123 sent",
            "aadhaar 234567890123             | ********0123",
            "mobile 9812340000 ok             | mobile ******0000 ok",
            "call +91-9812340000              | call ******0000",
            "a/c 123456789012 IFSC SBIN0001234| a/c ********9012 IFSC SBIN0001234",
            "mail ravi.kumar@example.com      | mail r***@example.com",
            "{\"password\":\"Secure@123\"}     | {\"password\":\"******\"}",
            "otp=482913 for login             | otp=****** for login",
            "Authorization: Bearer eyJhbGciOi | Authorization: ******",
            "amount 300000.00 emi 9893 roi 11.5| amount 300000.00 emi 9893 roi 11.5",
            "loan LN/PAT001/2027/000041 dpd 91 | loan LN/PAT001/2027/000041 dpd 91"})
    void masks(String in, String expected) {
        assertThat(PiiLogMasker.mask(in.trim())).contains(expected.trim());
    }

    /** Masking runs on every log line: hostile input must stay linear (SpotBugs REDOS review). */
    @Test
    void adversarialInputIsLinear() {
        String nasty = "password:" + " ".repeat(200_000) + "\"" + "9".repeat(200_000) + "@" + "a.".repeat(100_000);
        long t = System.nanoTime();
        for (int i = 0; i < 5; i++) {
            PiiLogMasker.mask(nasty + i);
        }
        assertThat((System.nanoTime() - t) / 1_000_000).as("ms for 5 x 700 KB hostile lines").isLessThan(3_000);
    }

    @Test
    void amountsDatesAndReferencesStayReadable() {
        String s = "Receipt RCP/PAT001/2027/0000004 of 12,539.58 on 2027-03-05 at 10:15:00 for 36 months";
        assertThat(PiiLogMasker.mask(s)).isEqualTo(s);
    }

    @Test
    void jsonLayoutIsOneMaskedLine() {
        LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
        MaskingJsonLayout layout = new MaskingJsonLayout();
        layout.setContext(ctx);
        layout.start();
        LoggingEvent e = new LoggingEvent("x", ctx.getLogger("in.secureedge.Test"), Level.WARN, "PAN \"{}\"\nnext",
                new RuntimeException("acct 123456789012"), new Object[] {"ABCDE1234F"});
        e.setMDCPropertyMap(java.util.Map.of("traceId", "abc123"));
        String out = layout.doLayout(e);
        assertThat(out.strip()).doesNotContain("\n").startsWith("{").endsWith("}");
        assertThat(out).contains("\"traceId\":\"abc123\"").contains("\"level\":\"WARN\"").contains("PAN \\\"******234F\\\"\\nnext")
                .contains("********9012").doesNotContain("123456789012").doesNotContain("ABCDE1234F");
    }
}
