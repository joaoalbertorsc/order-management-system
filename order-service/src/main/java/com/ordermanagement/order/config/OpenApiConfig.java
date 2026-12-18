package com.ordermanagement.order.config;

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
                .title("Order service API")
                .description("Receives orders over REST and publishes them to Kafka. Orders are stored asynchronously; query them in the processing-service.")
                .version(build != null ? build.getVersion() : "dev")
                .license(new License().name("MIT")));
    }
}
