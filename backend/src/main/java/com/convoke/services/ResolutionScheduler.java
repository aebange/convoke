package com.convoke.services;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.resolution.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class ResolutionScheduler {

    private final EventResolutionService eventResolutionService;

    public ResolutionScheduler(EventResolutionService eventResolutionService) {
        this.eventResolutionService = eventResolutionService;
    }

    @Scheduled(fixedDelayString = "${app.resolution.interval-ms:60000}")
    public void resolveExpired() {
        eventResolutionService.resolveExpired();
    }
}
