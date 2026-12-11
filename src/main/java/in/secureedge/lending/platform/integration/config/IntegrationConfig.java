package in.secureedge.lending.platform.integration.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({VerifyEdgeProperties.class, SmsProperties.class, ClamAvProperties.class, StorageProperties.class})
class IntegrationConfig {
}
