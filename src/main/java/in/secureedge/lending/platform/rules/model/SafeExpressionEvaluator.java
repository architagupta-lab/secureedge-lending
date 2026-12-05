package in.secureedge.lending.platform.rules.model;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.context.expression.MapAccessor;
import org.springframework.expression.Expression;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;

/**
 * Evaluates rule expressions safely. Allowed: variable names from the context map, numbers, true /
 * false / null, + - * / %, comparisons (== != &lt; &lt;= &gt; &gt;=), and / or / not / &amp;&amp; / || / !, parentheses.
 * Refused before parsing: type references T(...), new, bean refs @, #variables, method calls, indexing,
 * assignment, projections/selections, string literals. The SpEL context itself also forbids types,
 * constructors and bean references.
 */
public final class SafeExpressionEvaluator {

    private static final Pattern FORBIDDEN = Pattern.compile(
            "T\\s*\\(|\\bnew\\b|@|#|\\[|\\]|\\{|\\}|\\?\\.|\\.\\?|\\.\\!|\\.\\^|\\.\\$|'|\"|(?<![=!<>])=(?!=)|\\.[A-Za-z]");
    /** name followed by "(" = a method call, unless the name is a logical keyword used before a group. */
    private static final Pattern CALL = Pattern.compile("\\b([A-Za-z_][A-Za-z0-9_]*)\\s*\\(");
    private static final Set<String> GROUP_KEYWORDS = Set.of("and", "or", "not");
    private static final Pattern IDENT = Pattern.compile("\\b[A-Za-z_][A-Za-z0-9_]*\\b");
    private static final Set<String> KEYWORDS = Set.of("and", "or", "not", "true", "false", "null", "gt", "lt", "ge",
            "le", "eq", "ne", "div", "mod");
    private static final SpelExpressionParser PARSER = new SpelExpressionParser();

    private SafeExpressionEvaluator() {
    }

    /** @throws IllegalArgumentException if the expression uses anything outside the allowed grammar */
    public static Expression parse(String expression) {
        if (expression == null || expression.isBlank() || expression.length() > 500) {
            throw new IllegalArgumentException("Expression is empty or too long");
        }
        Matcher m = FORBIDDEN.matcher(expression);
        if (m.find()) {
            throw new IllegalArgumentException("Not allowed in a rule expression: '" + m.group() + "'");
        }
        Matcher call = CALL.matcher(expression);
        while (call.find()) {
            if (!GROUP_KEYWORDS.contains(call.group(1))) {
                throw new IllegalArgumentException("Method calls are not allowed: '" + call.group() + "'");
            }
        }
        return PARSER.parseExpression(expression);
    }

    public static boolean evaluate(String expression, Map<String, Object> context) {
        SimpleEvaluationContext ctx = SimpleEvaluationContext.forPropertyAccessors(new MapAccessor()).build();
        Boolean result = parse(expression).getValue(ctx, context, Boolean.class);
        if (result == null) {
            throw new IllegalArgumentException("Expression did not produce true/false");
        }
        return result;
    }

    /** Values of the variables the expression refers to, for the audit trail ("bureauScore=694; foirPct=21.12"). */
    public static String actualValues(String expression, Map<String, Object> context) {
        Map<String, Object> used = new TreeMap<>();
        Matcher m = IDENT.matcher(expression);
        while (m.find()) {
            String id = m.group();
            if (!KEYWORDS.contains(id) && context.containsKey(id)) {
                used.put(id, context.get(id));
            } else if (!KEYWORDS.contains(id)) {
                used.put(id, "<missing>");
            }
        }
        StringBuilder sb = new StringBuilder();
        used.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : "; ").append(k).append('=').append(v));
        return sb.toString();
    }
}
