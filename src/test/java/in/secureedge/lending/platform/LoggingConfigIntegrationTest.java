package in.secureedge.lending.platform;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.context.TestPropertySource;

/** The started application's logback-spring.xml: the real CONSOLE appender masks messages and stack traces. */
@TestPropertySource(properties = "secureedge.scheduling.enabled=false")
class LoggingConfigIntegrationTest extends PostgresIntegrationTest {

    @Test
    void consoleAppenderMasksPii() {
        LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
        var appender = (OutputStreamAppender<ILoggingEvent>) ctx.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).getAppender("CONSOLE");
        assertThat(appender).as("CONSOLE appender from logback-spring.xml").isNotNull();
        LoggingEvent e = new LoggingEvent("x", ctx.getLogger("in.secureedge.Test"), Level.ERROR, "Verify PAN {} for {}",
                new IllegalStateException("insert failed for mobile 9812340000, a/c 123456789012"),
                new Object[] {"ABCDE1234F", "ravi@example.com"});
        String out = new String(appender.getEncoder().encode(e), StandardCharsets.UTF_8);
        assertThat(out).contains("Verify PAN ******234F for r***@example.com")
                .contains("IllegalStateException").contains("******0000").contains("********9012")
                .doesNotContain("ABCDE1234F").doesNotContain("9812340000").doesNotContain("123456789012")
                .doesNotContain("ravi@example.com").doesNotContain("PARSER_ERROR");
    }
}
