package com.freesia.system.file.internal.config;

import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@MapperScan(basePackages = "com.freesia.system.file.internal", annotationClass = Mapper.class)
class FileConfiguration {}
