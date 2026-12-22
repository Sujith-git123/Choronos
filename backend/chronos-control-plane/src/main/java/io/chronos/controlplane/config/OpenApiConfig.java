package io.chronos.controlplane.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI chronosOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Chronos Distributed Job Scheduler API")
                .version("v1")
                .description("Control-plane API for submitting, inspecting, cancelling, and retrying distributed jobs."));
    }
}
