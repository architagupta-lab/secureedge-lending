package in.secureedge.lending.platform.common.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Enables @Async so @ApplicationModuleListener handlers (e.g. automatic KYC after submit) run off the
 * request thread. Uses Spring Boot's applicationTaskExecutor (tune with spring.task.execution.pool.*).
 */
@Configuration
@EnableAsync
class AsyncConfig {
}
