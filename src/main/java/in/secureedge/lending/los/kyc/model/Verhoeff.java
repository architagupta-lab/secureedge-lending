package in.secureedge.lending.los.kyc.model;

/** Verhoeff check-digit validation, the checksum of the 12-digit Aadhaar number (catches typos before a paid UIDAI call). */
public final class Verhoeff {

    private static final int[][] D = {
        {0, 1, 2, 3, 4, 5, 6, 7, 8, 9}, {1, 2, 3, 4, 0, 6, 7, 8, 9, 5}, {2, 3, 4, 0, 1, 7, 8, 9, 5, 6},
        {3, 4, 0, 1, 2, 8, 9, 5, 6, 7}, {4, 0, 1, 2, 3, 9, 5, 6, 7, 8}, {5, 9, 8, 7, 6, 0, 4, 3, 2, 1},
        {6, 5, 9, 8, 7, 1, 0, 4, 3, 2}, {7, 6, 5, 9, 8, 2, 1, 0, 4, 3}, {8, 7, 6, 5, 9, 3, 2, 1, 0, 4},
        {9, 8, 7, 6, 5, 4, 3, 2, 1, 0}};
    private static final int[][] P = {
        {0, 1, 2, 3, 4, 5, 6, 7, 8, 9}, {1, 5, 7, 6, 2, 8, 3, 0, 9, 4}, {5, 8, 0, 3, 7, 9, 6, 1, 4, 2},
        {8, 9, 1, 6, 0, 4, 3, 5, 2, 7}, {9, 4, 5, 3, 1, 2, 6, 8, 7, 0}, {4, 2, 8, 6, 5, 7, 3, 9, 0, 1},
        {2, 7, 9, 3, 8, 0, 6, 4, 1, 5}, {7, 0, 4, 6, 9, 1, 3, 2, 5, 8}};

    private Verhoeff() {
    }

    /** True when the digits (check digit last) pass the Verhoeff check. */
    public static boolean isValid(String digits) {
        if (digits == null || digits.isEmpty()) {
            return false;
        }
        int c = 0;
        int n = digits.length();
        for (int i = 0; i < n; i++) {
            char ch = digits.charAt(n - 1 - i);
            if (ch < '0' || ch > '9') {
                return false;
            }
            c = D[c][P[i % 8][ch - '0']];
        }
        return c == 0;
    }

    /** Aadhaar rules: 12 digits, first digit 2-9, valid checksum. */
    public static boolean isValidAadhaar(String aadhaar) {
        return aadhaar != null && aadhaar.matches("^[2-9][0-9]{11}$") && isValid(aadhaar);
    }
}
