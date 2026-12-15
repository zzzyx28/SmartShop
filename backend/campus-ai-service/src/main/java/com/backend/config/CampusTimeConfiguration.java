package com.backend.config;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class CampusTimeConfiguration {
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Bean
    Clock campusClock() {
        return Clock.system(ZONE);
    }
}
