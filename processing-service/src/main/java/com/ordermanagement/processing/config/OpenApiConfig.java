package com.ordermanagement.processing.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Title and description of the API shown in Swagger UI (/swagger-ui.html) and /v3/api-docs. */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI openApi(ObjectProvider<BuildProperties> buildProperties) {
        BuildProperties build = buildProperties.getIfAvailable();
        return new OpenAPI().info(new Info()
                .title("Processing service API")
                .description("Lists stored orders and moves them through their lifecycle.")
                .version(build != null ? build.getVersion() : "dev")
                .license(new License().name("MIT")));
    }
}
