package in.secureedge.lending.platform.common.util;

/** Masks PII for logs and API responses: keeps only the last 4 characters (Blueprint 7.4 rule 10). */
public final class Masking {

    private Masking() {
    }

    public static String last4(String value) {
        if (value == null || value.isBlank()) {
            return value;
        }
        String v = value.trim();
        if (v.length() <= 4) {
            return "X".repeat(v.length());
        }
        return "X".repeat(v.length() - 4) + v.substring(v.length() - 4);
    }

    public static String email(String email) {
        if (email == null || !email.contains("@")) {
            return email;
        }
        int at = email.indexOf('@');
        return email.charAt(0) + "***" + email.substring(at);
    }
}
