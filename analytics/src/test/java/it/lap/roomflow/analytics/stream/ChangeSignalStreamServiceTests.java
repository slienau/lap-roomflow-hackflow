package it.lap.roomflow.analytics.stream;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class ChangeSignalStreamServiceTests {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-09T10:15:02.789Z"), ZoneOffset.UTC);

    @Test
    void coalescesMultipleEventsOfSameKindIntoSingleSignalPerFlush() {
        ChangeSignalStreamService service = new ChangeSignalStreamService(FIXED_CLOCK);
        RecordingSseEmitter emitter = new RecordingSseEmitter();
        service.subscribe(emitter);
        emitter.clearSent();

        for (int i = 0; i < 5; i++) {
            service.onReadModelChanged(new ReadModelChangedEvent(ChangeKind.OCCUPANCY));
        }

        service.flushSignals();

        assertThat(emitter.sentPayloads()).containsExactly(
                "event:occupancy-changed\ndata: ",
                new ChangeSignalPayload(Instant.parse("2026-12-09T10:15:02Z")));

        emitter.clearSent();
        service.flushSignals();
        assertThat(emitter.sentPayloads()).isEmpty();
    }

    @Test
    void drainsPendingKindsWithNoSubscribersSoNewClientsGetNoReplay() {
        ChangeSignalStreamService service = new ChangeSignalStreamService(FIXED_CLOCK);
        service.onReadModelChanged(new ReadModelChangedEvent(ChangeKind.ROOMS));
        service.flushSignals();

        RecordingSseEmitter lateClient = new RecordingSseEmitter();
        service.subscribe(lateClient);
        lateClient.clearSent();

        service.flushSignals();
        assertThat(lateClient.sentPayloads()).isEmpty();
    }

    @Test
    void removesFailingClientWithoutBlockingHealthyClients() {
        ChangeSignalStreamService service = new ChangeSignalStreamService(FIXED_CLOCK);
        SseEmitter failingClient = new FailingAfterConnectSseEmitter();
        RecordingSseEmitter healthyClient = new RecordingSseEmitter();

        service.subscribe(failingClient);
        service.subscribe(healthyClient);
        healthyClient.clearSent();
        assertThat(service.activeClientCount()).isEqualTo(2);

        service.onReadModelChanged(new ReadModelChangedEvent(ChangeKind.BOOKINGS));
        service.flushSignals();

        assertThat(service.activeClientCount()).isEqualTo(1);
        assertThat(healthyClient.sentPayloads()).containsExactly(
                "event:bookings-changed\ndata: ",
                new ChangeSignalPayload(Instant.parse("2026-12-09T10:15:02Z")));
    }

    @Test
    void subscribeAfterShutdownRegistersNoClientAndSendsNothing() {
        ChangeSignalStreamService service = new ChangeSignalStreamService(FIXED_CLOCK);
        RecordingSseEmitter earlyClient = new RecordingSseEmitter();
        service.subscribe(earlyClient);
        earlyClient.clearSent();
        assertThat(service.activeClientCount()).isEqualTo(1);

        service.shutdown();
        assertThat(service.activeClientCount()).isZero();
        assertThat(earlyClient.isCompleted()).isTrue();

        RecordingSseEmitter lateClient = new RecordingSseEmitter();
        service.subscribe(lateClient);
        assertThat(service.activeClientCount()).isZero();
        assertThat(lateClient.isCompleted()).isTrue();
        assertThat(lateClient.sentPayloads()).isEmpty();

        service.onReadModelChanged(new ReadModelChangedEvent(ChangeKind.OCCUPANCY));
        service.flushSignals();
        service.sendHeartbeat();
        assertThat(earlyClient.sentPayloads()).isEmpty();
        assertThat(lateClient.sentPayloads()).isEmpty();
    }

    private static final class RecordingSseEmitter extends SseEmitter {

        private final List<Object> sent = new ArrayList<>();
        private boolean completed;

        private RecordingSseEmitter() {
            super(0L);
        }

        @Override
        public void complete() {
            completed = true;
        }

        boolean isCompleted() {
            return completed;
        }

        @Override
        public void send(SseEventBuilder builder) {
            for (ResponseBodyEmitter.DataWithMediaType item : builder.build()) {
                Object data = item.getData();
                if (!"\n".equals(data) && !"\n\n".equals(data) && !"data:".equals(data)) {
                    sent.add(data);
                }
            }
        }

        List<Object> sentPayloads() {
            return List.copyOf(sent);
        }

        void clearSent() {
            sent.clear();
        }
    }

    private static final class FailingAfterConnectSseEmitter extends SseEmitter {

        private boolean connected;

        private FailingAfterConnectSseEmitter() {
            super(0L);
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (!connected) {
                connected = true;
                return;
            }
            throw new IOException("Broken pipe");
        }
    }
}
