package kavalex.remembrancer;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Configuration;

@Configuration
@SpringBootApplication(scanBasePackages = "kavalex.remembrancer")
@ConfigurationPropertiesScan("kavalex.remembrancer")
public class RemembrancerConfig {
}
