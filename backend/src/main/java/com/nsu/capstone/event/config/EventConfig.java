package com.nsu.capstone.event.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

@Configuration
@PropertySource("classpath:config/event-search.properties")
@EnableConfigurationProperties({EventRegistrationProperties.class, EventSearchProperties.class})
public class EventConfig {}
