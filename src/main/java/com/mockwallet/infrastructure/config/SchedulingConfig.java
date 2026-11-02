package com.mockwallet.infrastructure.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables @Scheduled jobs (idempotency cleanup now; scheduled transfers in Phase 4). */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
