package in.secureedge.lending.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/** Task 46 (ZAP): the production profile must not serve the API documentation. */
class ProdProfileConfigTest {

    @Test
    void prodProfileTurnsApiDocsAndSwaggerUiOff() throws Exception {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("prod", new ClassPathResource("application-prod.yml"));
        assertThat(sources).isNotEmpty();
        assertThat(sources.get(0).getProperty("springdoc.api-docs.enabled")).isEqualTo(false);
        assertThat(sources.get(0).getProperty("springdoc.swagger-ui.enabled")).isEqualTo(false);
    }
}
