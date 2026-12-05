package in.secureedge.lending;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.modulith.Modulithic;

/**
 * Entry point of the SecureEdge lending platform.
 *
 * <p>Modules live under {@code platform.*}, {@code los.*} and {@code lms.*}. Each module is a
 * package annotated with {@code @ApplicationModule}; only its {@code api} package is visible to
 * other modules. See docs/ARCHITECTURE.md and Blueprint Section 6-7.
 */
@Modulithic(systemName = "SecureEdge Lending", sharedModules = "platform.common")
@SpringBootApplication
public class LendingApplication {

    public static void main(String[] args) {
        SpringApplication.run(LendingApplication.class, args);
    }
}
