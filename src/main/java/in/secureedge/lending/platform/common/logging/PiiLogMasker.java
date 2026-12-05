package in.secureedge.lending.platform.common.logging;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Masks personal data in log text (Blueprint 7.4 / 12: PII never in logs). Applied to every message and stack trace
 * by the Logback converters in logback-spring.xml, so a careless log call or a library exception cannot leak.
 * Keeps the last 4 characters so support can still correlate.
 */
public final class PiiLogMasker {

    private static final Pattern SECRET = Pattern.compile(
            "(?i)(\"?(?:password|passwd|pwd|secret|token|otp|pin|authorization)\"?\\s*[:=]\\s*\"?)(?:Bearer\\s+)?([^\"\\s,;}&]+)");
    private static final Pattern PAN = Pattern.compile("\\b[A-Z]{5}[0-9]{4}[A-Z]\\b");
    private static final Pattern AADHAAR = Pattern.compile("\\b[2-9][0-9]{3}[ -]?[0-9]{4}[ -]?[0-9]{4}\\b");
    private static final Pattern MOBILE = Pattern.compile("(?<![0-9])(?:\\+91[ -]?|0)?[6-9][0-9]{9}(?![0-9])");
    private static final Pattern ACCOUNT = Pattern.compile("(?<![0-9.])[0-9]{9,18}(?![0-9])");
    private static final Pattern EMAIL = Pattern.compile("\\b([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*@([A-Za-z0-9.-]+\\.[A-Za-z]{2,})\\b");

    private PiiLogMasker() {
    }

    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String s = SECRET.matcher(text).replaceAll("$1******");
        s = replace(PAN, s, 4);
        s = replace(AADHAAR, s, 4);
        s = replace(MOBILE, s, 4);
        s = replace(ACCOUNT, s, 4);
        return EMAIL.matcher(s).replaceAll("$1***@$2");
    }

    private static String replace(Pattern p, String s, int keep) {
        Matcher m = p.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = m.group().replaceAll("[ -]|\\+91", "");
            String tail = v.length() > keep ? v.substring(v.length() - keep) : v;
            m.appendReplacement(sb, Matcher.quoteReplacement("*".repeat(Math.max(4, v.length() - keep)) + tail));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
