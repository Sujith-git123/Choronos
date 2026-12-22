package io.chronos.controlplane;

import io.chronos.controlplane.config.ChronosProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import java.time.Clock;

@SpringBootApplication
@EntityScan(basePackages = "io.chronos.persistence.entity")
@EnableJpaRepositories(basePackages = "io.chronos.persistence.repository")
@EnableConfigurationProperties(ChronosProperties.class)
public class ChronosControlPlaneApplication {

    public static void main(String[] args) {
        SpringApplication.run(ChronosControlPlaneApplication.class, args);
    }

    @Bean
    public Clock systemClock() {
        return Clock.systemUTC();
    }
}
