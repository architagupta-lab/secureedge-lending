package in.secureedge.lending.platform.common.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables @Scheduled (outbox dispatcher). Turn off with secureedge.scheduling.enabled=false (e.g. some tests). */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "secureedge.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
class SchedulingConfig {
}
