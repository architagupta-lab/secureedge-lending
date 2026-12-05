package in.secureedge.lending.platform.common.config;

import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.security.UserContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.AuditorAware;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

/** Fills created_by / updated_by from the authenticated user (empty for system jobs). */
@Configuration
@EnableJpaAuditing(auditorAwareRef = "auditorAware")
class JpaAuditingConfig {

    @Bean
    AuditorAware<Long> auditorAware() {
        return () -> CurrentUser.optional().map(UserContext::userId);
    }
}
