package dev.geofence.service;

import dev.geofence.config.AppProperties;
import dev.geofence.web.ApiException;
import dev.geofence.web.ProblemCode;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Fan-out of live events to the browsers connected to THIS instance. Each client has a bounded
 * queue drained by its own virtual thread, so one slow browser never stalls the poller or the
 * others. On overflow the queue is dropped and the client is told to "resync" (re-read snapshot).
 */
@Component
public class LiveHub {

    record Event(String name, Object data) {
    }

    final class Client {
        final SseEmitter emitter = new SseEmitter(0L);
        final BlockingQueue<Event> queue;
        final AtomicBoolean open = new AtomicBoolean(true);

        Client(int capacity) {
            queue = new ArrayBlockingQueue<>(capacity);
        }

        void offer(Event e) {
            if (!queue.offer(e)) {
                queue.clear();
                queue.offer(new Event("resync", "overflow"));
            }
        }

        void drain() {
            try {
                while (open.get()) {
                    Event e = queue.take();
                    emitter.send(SseEmitter.event().name(e.name()).data(e.data()));
                }
            } catch (IOException | IllegalStateException | InterruptedException ex) {
                close();
            }
        }

        void close() {
            if (open.compareAndSet(true, false)) {
                clients.remove(this);
                try {
                    emitter.complete();
                } catch (RuntimeException ignored) {
                    // already gone
                }
            }
        }
    }

    private final Set<Client> clients = ConcurrentHashMap.newKeySet();
    private final AppProperties.Live props;

    public LiveHub(AppProperties props, MeterRegistry meters) {
        this.props = props.live();
        meters.gauge("live.clients", clients, Set::size);
    }

    public SseEmitter connect() {
        if (clients.size() >= props.maxClients()) {
            throw new dev.geofence.web.ApiException(dev.geofence.web.ProblemCode.FORBIDDEN, "Too many live clients");
        }
        Client c = new Client(props.clientQueue());
        clients.add(c);
        c.emitter.onCompletion(c::close);
        c.emitter.onTimeout(c::close);
        c.emitter.onError(t -> c.close());
        c.offer(new Event("hello", "ok"));
        Thread.ofVirtual().name("live-client").start(c::drain);
        return c.emitter;
    }

    public void broadcast(String name, Object data) {
        Event e = new Event(name, data);
        for (Client c : clients) {
            c.offer(e);
        }
    }

    public boolean hasClients() {
        return !clients.isEmpty();
    }
}
