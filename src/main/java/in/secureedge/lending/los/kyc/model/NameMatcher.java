package in.secureedge.lending.los.kyc.model;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Scores how well a name returned by a source (PAN register, bank, UPI) matches the applicant's name.
 * 0-100, word order independent, tolerant of initials, honorifics, punctuation and small spelling
 * differences (Jaro-Winkler per word). Pure Java; golden-tested in NameMatcherTest.
 *
 * <p>Rules:
 * <ul>
 *   <li>Each word of the shorter name is matched to its best unused word in the longer name.</li>
 *   <li>Exact word = 1.0; an initial matching a word's first letter = 0.7; otherwise Jaro-Winkler,
 *       counted only if >= 0.85 (else 0).</li>
 *   <li>Score = average word score x (0.7 + 0.3 x shorter/longer word count), so a missing middle
 *       name costs a little and a missing surname costs a lot.</li>
 * </ul>
 * Not covered: Hindi / regional-script transliteration (planned with the AI name-matching feature, Blueprint 16.2 #5).
 */
public final class NameMatcher {

    private static final Set<String> HONORIFICS = Set.of("MR", "MRS", "MS", "MISS", "DR", "SHRI", "SMT", "KUMARI",
            "SRI", "SHRIMATI", "MASTER", "LATE");
    private static final double INITIAL_SCORE = 0.7;
    private static final double MIN_WORD_SIMILARITY = 0.85;

    private NameMatcher() {
    }

    public static int score(String expected, String actual) {
        List<String> a = tokens(expected);
        List<String> b = tokens(actual);
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        List<String> shorter = a.size() <= b.size() ? a : b;
        List<String> longer = new ArrayList<>(a.size() <= b.size() ? b : a);
        double total = 0;
        for (String word : shorter) {
            int bestIdx = -1;
            double best = 0;
            for (int i = 0; i < longer.size(); i++) {
                double s = wordScore(word, longer.get(i));
                if (s > best) {
                    best = s;
                    bestIdx = i;
                }
            }
            if (bestIdx >= 0) {
                longer.remove(bestIdx);
            }
            total += best;
        }
        int shortCount = shorter.size();
        int longCount = Math.max(a.size(), b.size());
        double avg = total / shortCount;
        double coverage = 0.7 + 0.3 * ((double) shortCount / longCount);
        return (int) Math.round(avg * coverage * 100);
    }

    static List<String> tokens(String name) {
        if (name == null) {
            return List.of();
        }
        String n = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toUpperCase(Locale.ROOT).replaceAll("[^A-Z ]", " ");
        return Arrays.stream(n.trim().split("\\s+"))
                .filter(t -> !t.isEmpty() && !HONORIFICS.contains(t))
                .toList();
    }

    private static double wordScore(String x, String y) {
        if (x.equals(y)) {
            return 1.0;
        }
        if ((x.length() == 1 && y.startsWith(x)) || (y.length() == 1 && x.startsWith(y))) {
            return INITIAL_SCORE;
        }
        if (x.length() == 1 || y.length() == 1) {
            return 0;
        }
        double jw = jaroWinkler(x, y);
        return jw >= MIN_WORD_SIMILARITY ? jw : 0;
    }

    static double jaroWinkler(String s1, String s2) {
        int window = Math.max(0, Math.max(s1.length(), s2.length()) / 2 - 1);
        boolean[] m1 = new boolean[s1.length()];
        boolean[] m2 = new boolean[s2.length()];
        int matches = 0;
        for (int i = 0; i < s1.length(); i++) {
            for (int j = Math.max(0, i - window); j < Math.min(s2.length(), i + window + 1); j++) {
                if (!m2[j] && s1.charAt(i) == s2.charAt(j)) {
                    m1[i] = true;
                    m2[j] = true;
                    matches++;
                    break;
                }
            }
        }
        if (matches == 0) {
            return 0;
        }
        int t = 0;
        for (int i = 0, k = 0; i < s1.length(); i++) {
            if (m1[i]) {
                while (!m2[k]) {
                    k++;
                }
                if (s1.charAt(i) != s2.charAt(k)) {
                    t++;
                }
                k++;
            }
        }
        double m = matches;
        double jaro = (m / s1.length() + m / s2.length() + (m - t / 2.0) / m) / 3.0;
        int prefix = 0;
        while (prefix < Math.min(4, Math.min(s1.length(), s2.length())) && s1.charAt(prefix) == s2.charAt(prefix)) {
            prefix++;
        }
        return jaro + prefix * 0.1 * (1 - jaro);
    }
}
