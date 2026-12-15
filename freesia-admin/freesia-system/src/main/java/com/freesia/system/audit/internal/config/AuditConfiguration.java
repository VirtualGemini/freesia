package com.freesia.system.audit.internal.config;

import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;
import com.freesia.system.audit.internal.operation.service.OperationTimer;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@MapperScan(basePackages = "com.freesia.system.audit.internal", annotationClass = Mapper.class)
class AuditConfiguration implements WebMvcConfigurer {
    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new OperationTimer()).addPathPatterns("/api/**");
    }
}
