package com.mockwallet.webhook.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls WEBHOOK outbox rows. Safe on several instances (SKIP LOCKED). Rows stuck in PROCESSING
 * are released by the outbox recovery job (OutboxJobs), which covers both destinations.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.webhook.dispatcher.enabled", havingValue = "true", matchIfMissing = true)
class WebhookDispatcherJob {

    private static final int MAX_BATCHES_PER_RUN = 10;

    private final WebhookDispatcher dispatcher;
    private final WebhookProperties properties;

    @Scheduled(initialDelayString = "PT10S", fixedDelayString = "${app.webhook.dispatcher.fixed-delay:PT2S}")
    void run() {
        try {
            int batches = 0;
            while (dispatcher.dispatchBatch() == properties.dispatcher().batchSize() && ++batches < MAX_BATCHES_PER_RUN) {
                // full batch: more deliveries are probably due
            }
        } catch (RuntimeException e) {
            log.warn("Webhook dispatch run failed: {}", e.getClass().getSimpleName());
        }
    }
}
