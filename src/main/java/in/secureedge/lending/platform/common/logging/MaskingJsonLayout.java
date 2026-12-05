package in.secureedge.lending.platform.common.logging;

import ch.qos.logback.classic.pattern.ThrowableProxyConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.CoreConstants;
import ch.qos.logback.core.LayoutBase;
import java.time.Instant;

/**
 * One JSON object per line for central log collection (UAT / prod): @timestamp, level, logger, thread, traceId,
 * message and stack trace - message and trace PII-masked.
 */
public class MaskingJsonLayout extends LayoutBase<ILoggingEvent> {

    private final ThrowableProxyConverter trace = new ThrowableProxyConverter();

    @Override
    public void start() {
        trace.start();
        super.start();
    }

    @Override
    public String doLayout(ILoggingEvent e) {
        StringBuilder sb = new StringBuilder(256).append('{');
        field(sb, "@timestamp", Instant.ofEpochMilli(e.getTimeStamp()).toString()).append(',');
        field(sb, "level", e.getLevel().toString()).append(',');
        field(sb, "logger", e.getLoggerName()).append(',');
        field(sb, "thread", e.getThreadName()).append(',');
        String traceId = e.getMDCPropertyMap().get("traceId");
        if (traceId != null) {
            field(sb, "traceId", traceId).append(',');
        }
        field(sb, "message", PiiLogMasker.mask(e.getFormattedMessage()));
        if (e.getThrowableProxy() != null) {
            sb.append(',');
            field(sb, "stack", PiiLogMasker.mask(trace.convert(e)));
        }
        return sb.append('}').append(CoreConstants.LINE_SEPARATOR).toString();
    }

    private static StringBuilder field(StringBuilder sb, String name, String value) {
        sb.append('"').append(name).append("\":\"");
        for (char c : String.valueOf(value).toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"');
    }
}
