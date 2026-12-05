package in.secureedge.lending.platform.common.logging;

import ch.qos.logback.classic.pattern.MessageConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

/** Replaces Logback's %m / %msg / %message with a PII-masked message. */
public class MaskingMessageConverter extends MessageConverter {

    @Override
    public String convert(ILoggingEvent event) {
        return PiiLogMasker.mask(super.convert(event));
    }
}
