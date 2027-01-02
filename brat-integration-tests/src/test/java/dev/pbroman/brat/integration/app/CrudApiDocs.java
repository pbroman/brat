/*
 * Copyright (c) 2026 Per Broman
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package dev.pbroman.brat.integration.app;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * What the OpenAPI spec of {@link CrudApplication} says beyond what its endpoints show: the credentials
 * {@code /secure} accepts, so that Swagger UI can send them.
 */
@Configuration
public class CrudApiDocs {

    private static final String BEARER = "bearer";
    private static final String BASIC = "basic";
    private static final String API_KEY = "apiKey";

    /**
     * The spec's title and its security schemes.
     *
     * @return the part of the spec written by hand
     */
    @Bean
    public OpenAPI crudApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("BRAT CRUD test server")
                        .version("1")
                        .description("Accounts for /secure: admin / admin-password, and reader / reader-password."
                                + " POST /login answers with the account's token."))
                .components(new Components()
                        .addSecuritySchemes(
                                BEARER,
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")
                                        .description("admin-token or reader-token"))
                        .addSecuritySchemes(
                                BASIC,
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("basic"))
                        .addSecuritySchemes(
                                API_KEY,
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.APIKEY)
                                        .in(SecurityScheme.In.HEADER)
                                        .name("x-api-key")
                                        .description("admin-api-key or reader-api-key")));
    }

    /**
     * Marks the {@code /secure} endpoints as taking any one of the schemes, and drops the two credential headers
     * from their parameters, where Swagger UI would ask for them a second time.
     *
     * @return the customizer
     */
    @Bean
    public OpenApiCustomizer secureEndpoints() {
        return spec -> {
            for (var path : spec.getPaths().entrySet()) {
                if (!path.getKey().startsWith("/secure/")) {
                    continue;
                }
                for (var operation : path.getValue().readOperations()) {
                    operation.addSecurityItem(new SecurityRequirement().addList(BEARER));
                    operation.addSecurityItem(new SecurityRequirement().addList(BASIC));
                    operation.addSecurityItem(new SecurityRequirement().addList(API_KEY));
                    if (operation.getParameters() != null) {
                        operation.getParameters().removeIf(parameter -> "header".equals(parameter.getIn()));
                    }
                }
            }
        };
    }
}
