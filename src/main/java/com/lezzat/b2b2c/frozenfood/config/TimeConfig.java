package com.lezzat.b2b2c.frozenfood.config;

import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/**
 * Konfigurasi bean Clock terpusat (default zona Asia/Jakarta) agar seluruh logika
 * berbasis waktu dapat diuji secara deterministik.
 */
@Configuration
public class TimeConfig {

    @Bean
    public Clock clock(DeliveryProperties props) {
        String zone = (props != null && props.getSchedule() != null && props.getSchedule().getZone() != null)
                ? props.getSchedule().getZone()
                : "Asia/Jakarta";
        return Clock.system(ZoneId.of(zone));
    }
}
