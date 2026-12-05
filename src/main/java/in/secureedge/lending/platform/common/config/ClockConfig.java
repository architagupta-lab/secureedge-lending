package in.secureedge.lending.platform.common.config;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wall-clock time for rules that depend on the time of day (e.g. RBI recovery calls only 08:00-19:00 IST).
 * Business dates still come from BusinessDateService. Tests replace this bean to simulate any hour.
 */
@Configuration
class ClockConfig {

    static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    @Bean
    Clock clock() {
        return Clock.system(IST);
    }
}
