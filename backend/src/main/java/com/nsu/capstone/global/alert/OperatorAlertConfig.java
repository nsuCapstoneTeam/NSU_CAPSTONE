package com.nsu.capstone.global.alert;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OperatorAlertProperties.class)
@PropertySource("classpath:config/operator-alert.properties")
class OperatorAlertConfig {}
