package in.secureedge.lending.platform.common.conduct;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic intent reading of a customer's WhatsApp / SMS reply (keywords in English and Hindi). It is the non-AI
 * fallback of the WhatsApp bot and the built-in rules model; "talk to a human" and "stop" always win (Blueprint 16.5).
 */
public final class CustomerIntents {

    public enum Intent { HUMAN, STOP_CALLS, STOP_WHATSAPP, DISPUTE, COMPLAINT, PROMISE, PAY, HELP, UNKNOWN }

    public record Reading(Intent intent, LocalDate ptpDate, BigDecimal ptpAmount) {
    }

    private static final Pattern PROMISE = Pattern.compile(
            "(?:promise|ptp|will pay|pay on)\\D*(\\d{1,2}[-/.]\\d{1,2}[-/.]\\d{2,4}|\\d{4}-\\d{2}-\\d{2})\\D+(\\d[\\d,]*(?:\\.\\d{1,2})?)");
    private static final DateTimeFormatter[] DATES = {DateTimeFormatter.ofPattern("d-M-uuuu"), DateTimeFormatter.ofPattern("d/M/uuuu"),
        DateTimeFormatter.ofPattern("d.M.uuuu"), DateTimeFormatter.ofPattern("d-M-uu"), DateTimeFormatter.ofPattern("d/M/uu"),
        DateTimeFormatter.ISO_LOCAL_DATE};

    private CustomerIntents() {
    }

    public static Reading read(String text) {
        String t = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        if (t.matches(".*\\b(agent|human|person|officer|manager|call me|talk to)\\b.*") || t.contains("बात")) {
            return new Reading(Intent.HUMAN, null, null);
        }
        if (t.matches(".*\\bstop (calls?|calling)\\b.*") || t.contains("कॉल बंद")) {
            return new Reading(Intent.STOP_CALLS, null, null);
        }
        if (t.matches("^(stop|unsubscribe|opt ?out)\\b.*") || t.contains("बंद")) {
            return new Reading(Intent.STOP_WHATSAPP, null, null);
        }
        if (t.matches(".*\\b(dispute|disagree|wrong amount|not my loan|already paid)\\b.*")) {
            return new Reading(Intent.DISPUTE, null, null);
        }
        if (t.matches(".*\\b(complain|complaint|harass\\w*|grievance)\\b.*") || t.contains("शिकायत")) {
            return new Reading(Intent.COMPLAINT, null, null);
        }
        Matcher m = PROMISE.matcher(t);
        if (m.find()) {
            LocalDate d = date(m.group(1));
            if (d != null) {
                return new Reading(Intent.PROMISE, d, new BigDecimal(m.group(2).replace(",", "")));
            }
        }
        if (t.matches(".*\\b(pay|link|upi)\\b.*")) {
            return new Reading(Intent.PAY, null, null);
        }
        if (t.matches(".*\\b(help|menu|hi|hello)\\b.*")) {
            return new Reading(Intent.HELP, null, null);
        }
        return new Reading(Intent.UNKNOWN, null, null);
    }

    private static LocalDate date(String s) {
        for (DateTimeFormatter f : DATES) {
            try {
                return LocalDate.parse(s, f);
            } catch (DateTimeParseException ignored) {
                // try the next format
            }
        }
        return null;
    }
}
