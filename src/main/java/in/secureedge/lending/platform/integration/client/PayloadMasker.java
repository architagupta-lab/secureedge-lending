package in.secureedge.lending.platform.integration.client;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Masks PII inside JSON payloads before they are logged (Blueprint 7.4 rule 10, 11.1).
 * Masks values of known sensitive keys and any PAN-shaped or long digit strings anywhere.
 */
public final class PayloadMasker {

    private static final Pattern SENSITIVE_KEY = Pattern.compile(
            "(\"(?:pan|accountNumber|account_number|mobile|aadhaar|aadhaarNumber|uid|vid)\"\\s*:\\s*\")([^\"]*)(\")",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PAN = Pattern.compile("\\b[A-Z]{5}[0-9]{4}[A-Z]\\b");
    private static final Pattern LONG_DIGITS = Pattern.compile("\\b(\\d{5,})(\\d{4})\\b");

    private PayloadMasker() {
    }

    public static String mask(String json) {
        if (json == null) {
            return null;
        }
        Matcher m = SENSITIVE_KEY.matcher(json);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + last4(m.group(2)) + m.group(3)));
        }
        m.appendTail(sb);
        String out = PAN.matcher(sb.toString()).replaceAll(r -> last4(r.group()));
        return LONG_DIGITS.matcher(out).replaceAll(r -> "X".repeat(r.group(1).length()) + r.group(2));
    }

    private static String last4(String v) {
        if (v.length() <= 4) {
            return "X".repeat(v.length());
        }
        return "X".repeat(v.length() - 4) + v.substring(v.length() - 4);
    }
}
