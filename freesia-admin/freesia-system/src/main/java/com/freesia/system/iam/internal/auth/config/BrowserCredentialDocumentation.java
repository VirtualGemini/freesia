package com.freesia.system.iam.internal.auth.config;

import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.framework.security.RequirePermission;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiLocaleCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;

import java.lang.annotation.Annotation;
import java.util.List;
import java.util.Locale;

/** Describe the same method/class policy and browser POSTs as the access interceptor and CSRF filter. */
@Component
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true")
class BrowserCredentialDocumentation implements OperationCustomizer, OpenApiLocaleCustomizer {
    private static final String ACCESS = "Authorization";
    private final MessageSource messages;

    BrowserCredentialDocumentation(MessageSource messages) {
        this.messages = messages;
    }

    @Override
    public Operation customize(Operation operation, HandlerMethod handler) {
        var permission = find(handler, RequirePermission.class);
        boolean required = permission != null || find(handler, RequireAuthenticated.class) != null;
        var parameters = operation.getParameters();
        boolean header = parameters != null && parameters.removeIf(p -> ACCESS.equalsIgnoreCase(p.getName()));
        if (required || header) {
            operation.addSecurityItem(new SecurityRequirement().addList(ACCESS));
            if (!required && operation.getSecurity().size() == 1) operation.addSecurityItem(new SecurityRequirement());
            operation.getResponses().addApiResponse("401", error("401")).addApiResponse("403", error("403"));
        }
        if (permission != null) {
            operation.setDescription(messages.getMessage("iam.message.openapi.permission",
                    new Object[]{permission.value()}, LocaleContextHolder.getLocale()));
        }
        return operation;
    }

    @Override
    public void customise(OpenAPI api, Locale locale) {
        api.getComponents().addSecuritySchemes(ACCESS, new SecurityScheme().name(ACCESS)
                .type(SecurityScheme.Type.APIKEY).in(SecurityScheme.In.HEADER)
                .description(messages.getMessage("iam.message.openapi.authorization", null, locale)));
        api.getComponents().addSecuritySchemes("RefreshCookie", new SecurityScheme().name(BrowserCredentials.COOKIE)
                .type(SecurityScheme.Type.APIKEY).in(SecurityScheme.In.COOKIE));
        api.getPaths().forEach((path, item) -> {
            if (item.getPost() == null || !BrowserCredentials.ENDPOINTS.contains(path)) return;
            var post = item.getPost();
            post.addParametersItem(new HeaderParameter().name(BrowserCredentials.CSRF_HEADER).required(true)
                    .description(messages.getMessage("iam.message.openapi.csrf", null, locale))
                    .schema(new StringSchema()._enum(List.of(BrowserCredentials.CSRF_VALUE))._default(BrowserCredentials.CSRF_VALUE)));
            post.getResponses().addApiResponse("403", error("403"));
        });
    }

    private static ApiResponse error(String status) {
        return new ApiResponse().$ref("#/components/responses/Error" + status);
    }

    private static <A extends Annotation> A find(HandlerMethod method, Class<A> type) {
        A annotation = method.getMethodAnnotation(type);
        return annotation != null ? annotation : AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), type);
    }
}
