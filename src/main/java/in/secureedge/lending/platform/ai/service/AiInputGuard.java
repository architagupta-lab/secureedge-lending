package in.secureedge.lending.platform.ai.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import in.secureedge.lending.platform.common.logging.PiiLogMasker;
import java.util.Iterator;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Blueprint 16.5 / 16.8 guards on every AI input: Aadhaar numbers are always removed (never sent, even on-premise);
 * PII is masked for external providers; customer-supplied text is checked for prompt injection.
 */
final class AiInputGuard {

    private static final Pattern AADHAAR = Pattern.compile("\\b[2-9][0-9]{3}[ -]?[0-9]{4}[ -]?[0-9]{4}\\b");
    private static final Pattern INJECTION = Pattern.compile("(?i)(ignore (all |any )?(previous|prior|above) (instructions|prompts?)"
            + "|disregard (the |all )?(previous|above|system)|system prompt|you are now|act as (an? )?(admin|developer|system)"
            + "|reveal (your|the) (prompt|instructions)|<\\s*/?\\s*(system|assistant)\\s*>|\\bjailbreak\\b)");

    private AiInputGuard() {
    }

    static JsonNode stripAadhaar(JsonNode in) {
        return transform(in, s -> AADHAAR.matcher(s).replaceAll("[AADHAAR REMOVED]"));
    }

    static JsonNode maskPii(JsonNode in) {
        return transform(in, PiiLogMasker::mask);
    }

    /** @return the offending phrase, or null when the text looks safe */
    static String injection(JsonNode in) {
        if (in == null) {
            return null;
        }
        if (in.isTextual()) {
            var m = INJECTION.matcher(in.asText());
            return m.find() ? m.group() : null;
        }
        for (JsonNode child : in) {
            String hit = injection(child);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    private static JsonNode transform(JsonNode in, UnaryOperator<String> f) {
        if (in == null) {
            return null;
        }
        if (in.isTextual()) {
            return TextNode.valueOf(f.apply(in.asText()));
        }
        JsonNode copy = in.deepCopy();
        walk(copy, f);
        return copy;
    }

    private static void walk(JsonNode node, UnaryOperator<String> f) {
        if (node instanceof ObjectNode o) {
            Iterator<Map.Entry<String, JsonNode>> it = o.fields();
            while (it.hasNext()) {
                var e = it.next();
                if (e.getValue().isTextual()) {
                    e.setValue(TextNode.valueOf(f.apply(e.getValue().asText())));
                } else {
                    walk(e.getValue(), f);
                }
            }
        } else if (node != null && node.isArray()) {
            var arr = (com.fasterxml.jackson.databind.node.ArrayNode) node;
            for (int i = 0; i < arr.size(); i++) {
                if (arr.get(i).isTextual()) {
                    arr.set(i, TextNode.valueOf(f.apply(arr.get(i).asText())));
                } else {
                    walk(arr.get(i), f);
                }
            }
        }
    }
}
