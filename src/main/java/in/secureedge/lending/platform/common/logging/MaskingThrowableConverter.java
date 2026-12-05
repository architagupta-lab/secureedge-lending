package in.secureedge.lending.platform.common.logging;

import ch.qos.logback.classic.pattern.ExtendedThrowableProxyConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.CoreConstants;

/**
 * Replaces Spring Boot's %wEx (stack trace preceded by a line break): exception messages often carry data
 * (SQL parameter values, request bodies), so the whole trace is masked.
 */
public class MaskingThrowableConverter extends ExtendedThrowableProxyConverter {

    @Override
    public String convert(ILoggingEvent event) {
        String trace = super.convert(event);
        return trace.isEmpty() ? trace : CoreConstants.LINE_SEPARATOR + PiiLogMasker.mask(trace);
    }
}
