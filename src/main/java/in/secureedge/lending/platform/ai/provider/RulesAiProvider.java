package in.secureedge.lending.platform.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import in.secureedge.lending.platform.ai.api.AiFeature;
import in.secureedge.lending.platform.common.conduct.CustomerIntents;
import in.secureedge.lending.platform.common.conduct.RecoveryConduct;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Built-in, on-premise, deterministic provider ("RULES / rules-1" in the model registry): no customer data leaves the
 * bank. Features that need a real model (OCR, LLM, face, speech, ML) plug in their own provider beans.
 *
 * <p>SANCTION_CONSISTENCY (Blueprint 16.2 #15): cross-checks the sanctioned terms against the KFS record and against
 * the numbers actually printed in each generated document (sanction letter, KFS, loan agreement) before eSign.
 * NACH_BOUNCE_PREDICTION, EMI_REMINDER_ORCHESTRATION (send hour), WHATSAPP_BOT (keyword intents) and CALL_MONITORING
 * (recovery-conduct phrases) are rule baselines that a vendor model replaces through its own provider bean.
 */
@Component
class RulesAiProvider implements AiProvider {

    private static final Set<AiFeature> SUPPORTED = java.util.EnumSet.of(AiFeature.SANCTION_CONSISTENCY,
            AiFeature.NACH_BOUNCE_PREDICTION, AiFeature.EMI_REMINDER_ORCHESTRATION, AiFeature.WHATSAPP_BOT,
            AiFeature.CALL_MONITORING);
    private static final Pattern NUMBER = Pattern.compile("\\d[\\d,]*(?:\\.\\d+)?");
    private final ObjectMapper json;

    RulesAiProvider(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public String code() {
        return "RULES";
    }

    @Override
    public boolean external() {
        return false;
    }

    @Override
    public boolean supports(AiFeature feature) {
        return SUPPORTED.contains(feature);
    }

    @Override
    public Output invoke(AiFeature feature, String promptVersion, JsonNode in) {
        return switch (feature) {
            case SANCTION_CONSISTENCY -> sanctionConsistency(in);
            case NACH_BOUNCE_PREDICTION -> bounceRisk(in);
            case EMI_REMINDER_ORCHESTRATION -> sendHour(in);
            case WHATSAPP_BOT -> intent(in);
            case CALL_MONITORING -> callMonitoring(in);
            default -> throw new IllegalArgumentException("RULES does not support " + feature);
        };
    }

    // ------------------------------------------------------------------ 16.3 post-disbursal communication

    /** Bounce risk from repayment behaviour: any bounce in 180 days, a broken promise, or current arrears. */
    private Output bounceRisk(JsonNode in) {
        int bounces = in.path("bounces180d").asInt();
        int broken = in.path("brokenPtps").asInt();
        int dpd = in.path("dpd").asInt();
        List<String> reasons = new ArrayList<>();
        int score = 0;
        if (bounces > 0) {
            score += 40 + Math.min(bounces - 1, 3) * 10;
            reasons.add(bounces + " mandate bounce(s) in the last 180 days");
        }
        if (broken > 0) {
            score += 30;
            reasons.add(broken + " broken promise(s) to pay");
        }
        if (dpd > 0) {
            score += 30;
            reasons.add("currently " + dpd + " days past due");
        }
        if (!in.path("autoDebit").asBoolean()) {
            score += 10;
            reasons.add("no auto-debit mandate");
        }
        score = Math.min(score, 100);
        if (reasons.isEmpty()) {
            reasons.add("clean repayment record with auto-debit");
        }
        ObjectNode out = json.createObjectNode();
        out.put("score", score);
        out.put("highRisk", score >= 40);
        return new Output(out, BigDecimal.ONE, reasons, BigDecimal.ZERO, "rules-1");
    }

    /** Best hour: the hour the customer most often read / replied before, inside the step's window. */
    private Output sendHour(JsonNode in) {
        int from = in.path("hoursFrom").asInt(9);
        int to = in.path("hoursTo").asInt(19);
        int[] count = new int[24];
        in.path("engagedHours").forEach(h -> {
            int x = h.asInt(-1);
            if (x >= from && x < to) {
                count[x]++;
            }
        });
        int best = from;
        for (int h = from; h < to; h++) {
            if (count[h] > count[best]) {
                best = h;
            }
        }
        ObjectNode out = json.createObjectNode();
        out.put("sendHour", best);
        String reason = count[best] > 0 ? "customer engaged " + count[best] + " time(s) around " + best + ":00"
                : "no engagement history - start of the permitted window";
        return new Output(out, count[best] > 0 ? BigDecimal.ONE : new BigDecimal("0.50"), List.of(reason), BigDecimal.ZERO,
                "rules-1");
    }

    private Output intent(JsonNode in) {
        var r = CustomerIntents.read(in.path("text").asText());
        ObjectNode out = json.createObjectNode();
        out.put("intent", r.intent().name());
        if (r.ptpDate() != null) {
            out.put("ptpDate", r.ptpDate().toString());
            out.put("ptpAmount", r.ptpAmount());
        }
        boolean known = r.intent() != CustomerIntents.Intent.UNKNOWN;
        return new Output(out, known ? BigDecimal.ONE : new BigDecimal("0.30"),
                List.of(known ? "keyword match: " + r.intent() : "no keyword matched"), BigDecimal.ZERO, "rules-1");
    }

    private Output callMonitoring(JsonNode in) {
        List<String> flags = RecoveryConduct.violations(in.path("transcript").asText());
        if (in.path("disclosureMissing").asBoolean()) {
            flags = new ArrayList<>(flags);
            flags.add("automated-call disclosure not spoken");
        }
        ObjectNode out = json.createObjectNode();
        out.put("compliant", flags.isEmpty());
        out.set("flags", json.valueToTree(flags));
        return new Output(out, BigDecimal.ONE, flags.isEmpty() ? List.of("no recovery-conduct issue found") : flags,
                BigDecimal.ZERO, "rules-1");
    }

    // ------------------------------------------------------------------ 16.2 sanction consistency

    private Output sanctionConsistency(JsonNode in) {
        JsonNode t = in.path("terms");
        JsonNode k = in.path("kfs");
        List<String> issues = new ArrayList<>();
        int checks = 0;
        if (!t.path("sanctionId").asText().equals(k.path("sanctionId").asText())) {
            issues.add("KFS was generated for sanction " + k.path("sanctionId").asText() + ", the current sanction is "
                    + t.path("sanctionId").asText() + " - regenerate the documents");
        }
        checks++;
        for (String f : List.of("amount", "roi", "tenureMonths", "emi", "processingFee", "feeGst")) {
            if (k.has(f)) { // structured KFS fields, when the KFS record carries them
                checks++;
                if (!same(t.path(f), k.path(f))) {
                    issues.add("KFS " + f + " " + plain(k.path(f)) + " differs from the sanction " + plain(t.path(f)));
                }
            }
        }
        checks++;
        BigDecimal net = dec(t.path("amount")).subtract(dec(t.path("processingFee"))).subtract(dec(t.path("feeGst")));
        if (net.compareTo(dec(k.path("netDisbursed"))) != 0) {
            issues.add("KFS net disbursal " + plain(k.path("netDisbursed")) + " should be " + net.stripTrailingZeros().toPlainString()
                    + " (amount - processing fee - GST)");
        }
        checks++;
        // RBI KFS: total amount payable = principal + total interest + all charges (processing fee and its GST)
        BigDecimal payable = dec(t.path("amount")).add(dec(k.path("totalInterest"))).add(dec(t.path("processingFee")))
                .add(dec(t.path("feeGst")));
        if (payable.compareTo(dec(k.path("totalPayable"))) != 0) {
            issues.add("KFS total payable " + plain(k.path("totalPayable")) + " is not principal + interest + charges "
                    + payable.stripTrailingZeros().toPlainString());
        }
        for (JsonNode doc : in.path("documents")) {
            Set<BigDecimal> printed = numbers(doc.path("text").asText());
            String name = doc.path("name").asText();
            for (String f : doc.path("mustShow").isArray() ? fields(doc.path("mustShow")) : List.of("amount", "roi", "tenureMonths")) {
                checks++;
                JsonNode v = t.has(f) ? t.path(f) : k.path(f);
                if (!printed.contains(dec(v).stripTrailingZeros())) {
                    issues.add(name + " does not show the " + f + " " + plain(v));
                }
            }
        }
        ObjectNode out = json.createObjectNode();
        out.put("consistent", issues.isEmpty());
        out.put("checks", checks);
        out.set("mismatches", json.valueToTree(issues));
        List<String> reasons = issues.isEmpty() ? List.of("All " + checks + " checks passed: sanction, KFS and documents agree") : issues;
        return new Output(out, BigDecimal.ONE, reasons, BigDecimal.ZERO, "rules-1");
    }

    private static List<String> fields(JsonNode arr) {
        List<String> l = new ArrayList<>();
        arr.forEach(x -> l.add(x.asText()));
        return l;
    }

    /** Every number printed in the text, normalised (Indian grouping and trailing zeros ignored). */
    static Set<BigDecimal> numbers(String text) {
        Set<BigDecimal> s = new HashSet<>();
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            try {
                s.add(new BigDecimal(m.group().replace(",", "")).stripTrailingZeros());
            } catch (NumberFormatException ignored) {
                // a stray comma-only token
            }
        }
        return s;
    }

    /** 295690 rather than 2.9569E+5 - reasons are read by people (Blueprint 16.8). */
    private static String plain(JsonNode n) {
        return dec(n).stripTrailingZeros().toPlainString();
    }

    private static boolean same(JsonNode a, JsonNode b) {
        return !a.isMissingNode() && !b.isMissingNode() && dec(a).compareTo(dec(b)) == 0;
    }

    private static BigDecimal dec(JsonNode n) {
        return n.isMissingNode() || n.isNull() ? BigDecimal.ZERO : new BigDecimal(n.asText()).setScale(6, RoundingMode.HALF_UP);
    }
}
