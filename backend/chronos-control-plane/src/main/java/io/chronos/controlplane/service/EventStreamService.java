package io.chronos.controlplane.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Bounded Server-Sent Events hub broadcasting live metrics snapshots and job state transitions.
 */
@Service
public class EventStreamService {
    private static final Logger log = LoggerFactory.getLogger(EventStreamService.class);
    private static final int MAX_SUBSCRIBERS = 100;
    private static final long EMITTER_TIMEOUT_MS = 5 * 60 * 1000L;

    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
    private final MetricsQueryService metricsService;

    public EventStreamService(MetricsQueryService metricsService) {
        this.metricsService = metricsService;
    }

    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> {
            emitter.complete();
            emitters.remove(emitter);
        });
        emitter.onError(ex -> emitters.remove(emitter));

        synchronized (this) {
            while (emitters.size() >= MAX_SUBSCRIBERS && !emitters.isEmpty()) {
                try {
                    SseEmitter oldest = emitters.removeFirst();
                    oldest.complete();
                } catch (java.util.NoSuchElementException ignored) {
                    break;
                }
            }
            emitters.add(emitter);
        }

        try {
            emitter.send(SseEmitter.event()
                    .name("metrics.snapshot")
                    .data(metricsService.getOverview()));
        } catch (IOException | RuntimeException e) {
            emitters.remove(emitter);
            emitter.complete();
        }
        return emitter;
    }

    @Scheduled(fixedRate = 2_000L)
    public void broadcastMetricsSnapshot() {
        if (emitters.isEmpty()) {
            return;
        }
        try {
            MetricsQueryService.OverviewMetrics snapshot = metricsService.getOverview();
            broadcast("metrics.snapshot", snapshot);
        } catch (RuntimeException e) {
            log.warn("Skipped SSE metrics broadcast due to error: {}", e.getMessage());
        }
    }

    public void broadcast(String eventName, Object payload) {
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name(eventName).data(payload));
            } catch (IOException | IllegalStateException e) {
                emitters.remove(emitter);
            }
        }
    }

    public int subscriberCount() {
        return emitters.size();
    }
}
