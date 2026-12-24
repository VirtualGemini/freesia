package com.freesia.framework.web.autoconfigure;

import com.freesia.common.error.CommonErrorCode;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.OpenApiLocaleCustomizer;
import org.springdoc.core.service.OpenAPIService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The server URL must remain relative to the browser, including behind the same-origin proxy. */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true")
public class ApiDocumentation {
    @Bean
    OpenApiLocaleCustomizer apiContract(MessageSource messages, OpenAPIService service,
                                        @Value("${freesia.product.admin-name}") String title,
                                        @Value("${freesia.product.version}") String version) {
        return (api, locale) -> {
            api.info(new Info().title(title).version(version)
                    .description(messages.getMessage("app.message.openapi.description", null, locale)));
            api.setServers(List.of(new Server().url("/")));
            // Springdoc's built-in schema resolver uses the JVM locale, not the selected document.
            api.getComponents().getSchemas().values().forEach(schema -> service.resolveProperties(schema, locale));
            describeErrors(api, messages, locale);
        };
    }

    private static void describeErrors(OpenAPI api, MessageSource messages, Locale locale) {
        api.getComponents().addSchemas("ApiError", new ObjectSchema()
                .required(List.of("code", "msg", "data"))
                .addProperty("code", new IntegerSchema()).addProperty("msg", new StringSchema())
                .addProperty("data", new Schema<>().types(Set.of("null"))));
        for (var code : List.of(CommonErrorCode.BAD_REQUEST, CommonErrorCode.UNAUTHORIZED, CommonErrorCode.FORBIDDEN,
                CommonErrorCode.PAYLOAD_TOO_LARGE, CommonErrorCode.TOO_MANY_REQUESTS, CommonErrorCode.INTERNAL_ERROR,
                CommonErrorCode.BAD_GATEWAY, CommonErrorCode.SERVICE_UNAVAILABLE)) {
            api.getComponents().addResponses("Error" + code.httpStatus(), new ApiResponse()
                    .description(messages.getMessage(code.i18nKey(), null, locale))
                    .content(new Content().addMediaType("application/json", new MediaType()
                            .schema(new Schema<>().$ref("#/components/schemas/ApiError")))));
        }
        api.getPaths().values().forEach(item -> item.readOperations().forEach(operation -> {
            if (operation.getRequestBody() != null || operation.getParameters() != null) {
                operation.getResponses().addApiResponse("400", new ApiResponse().$ref("#/components/responses/Error400"));
            }
            operation.getResponses().addApiResponse("500", new ApiResponse().$ref("#/components/responses/Error500"));
        }));
    }
}
