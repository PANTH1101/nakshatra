package com.nakshatra.common.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {
    @Bean
    OpenAPI nakshatraOpenApi() {
        return new OpenAPI().info(new Info().title("Nakshatra API")
                .description("Backend APIs for the Nakshatra AI-Powered Job Recruitment Platform.")
                .version("1.0.0"));
    }
}
