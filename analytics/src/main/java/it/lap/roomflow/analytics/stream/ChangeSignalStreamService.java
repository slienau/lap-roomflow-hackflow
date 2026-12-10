package it.lap.roomflow.analytics.stream;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Coalesces post-commit read-model change notifications and broadcasts them as SSE change signals.
 * Kafka listener threads only mark dirty kinds here; all SSE writes happen on scheduler threads.
 */
@Service
public class ChangeSignalStreamService {

    private static final Logger log = LoggerFactory.getLogger(ChangeSignalStreamService.class);

    private final Clock clock;
    private final Set<ChangeKind> pendingKinds = ConcurrentHashMap.newKeySet();
    private final Set<SseEmitter> emitters = ConcurrentHashMap.newKeySet();
    private volatile boolean closing;

    public ChangeSignalStreamService(Clock clock) {
        this.clock = clock;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onReadModelChanged(ReadModelChangedEvent event) {
        pendingKinds.add(event.kind());
    }

    SseEmitter subscribe() {
        return subscribe(new SseEmitter(0L));
    }

    SseEmitter subscribe(SseEmitter emitter) {
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> {
            emitters.remove(emitter);
            completeQuietly(emitter);
        });
        emitter.onError(ex -> emitters.remove(emitter));

        if (closing) {
            // Shutting down: answer at once instead of opening a stream that would hold up graceful shutdown.
            completeQuietly(emitter);
            return emitter;
        }
        synchronized (emitter) {
            try {
                emitter.send(SseEmitter.event().comment("connected"));
                emitters.add(emitter);
                if (closing) {
                    // shutdown() started while this client connected and may have missed it.
                    emitters.remove(emitter);
                    completeQuietly(emitter);
                }
            } catch (Exception ex) {
                log.debug("Failed to initialize SSE client", ex);
                completeQuietly(emitter);
            }
        }
        return emitter;
    }

    @Scheduled(fixedDelayString = "${roomflow.analytics.stream.signal-interval}")
    void flushSignals() {
        for (ChangeKind kind : ChangeKind.values()) {
            // Drain pending kinds even with zero subscribers so new clients never receive old signals.
            if (!pendingKinds.remove(kind) || emitters.isEmpty()) {
                continue;
            }
            ChangeSignalPayload payload = new ChangeSignalPayload(clock.instant().truncatedTo(ChronoUnit.SECONDS));
            broadcast(() -> SseEmitter.event()
                    .name(kind.eventName())
                    .data(payload, MediaType.APPLICATION_JSON));
        }
    }

    @Scheduled(
            initialDelayString = "${roomflow.analytics.stream.heartbeat-interval}",
            fixedDelayString = "${roomflow.analytics.stream.heartbeat-interval}")
    void sendHeartbeat() {
        if (emitters.isEmpty()) {
            return;
        }
        broadcast(() -> SseEmitter.event().comment("heartbeat"));
    }

    @EventListener(ContextClosedEvent.class)
    @PreDestroy
    void shutdown() {
        closing = true;
        for (SseEmitter emitter : emitters) {
            synchronized (emitter) {
                emitters.remove(emitter);
                completeQuietly(emitter);
            }
        }
    }

    int activeClientCount() {
        return emitters.size();
    }

    private void broadcast(Supplier<SseEmitter.SseEventBuilder> eventSupplier) {
        if (closing) {
            return;
        }
        for (SseEmitter emitter : emitters) {
            synchronized (emitter) {
                if (closing) {
                    // shutdown() completes this emitter; never write to it after that.
                    return;
                }
                try {
                    emitter.send(eventSupplier.get());
                } catch (Exception ex) {
                    emitters.remove(emitter);
                    completeQuietly(emitter);
                    log.debug("Removed disconnected SSE client", ex);
                }
            }
        }
    }

    private static void completeQuietly(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (Exception ignored) {
            // Emitter is already completed or disconnected.
        }
    }
}
