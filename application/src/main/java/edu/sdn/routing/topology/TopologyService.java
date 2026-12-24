package edu.sdn.routing.topology;

import edu.sdn.routing.onos.OnosClient;
import edu.sdn.routing.onos.OnosException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;

@Service
public class TopologyService {
    private static final Logger log = LoggerFactory.getLogger(TopologyService.class);
    private final OnosClient onos;
    private volatile Status status = new Status(null, null, "Waiting for first ONOS read");

    public record Status(Topology topology, Instant lastAttempt, String error) {}

    public TopologyService(OnosClient onos) {
        this.onos = onos;
    }

    public Status status() {
        return status;
    }

    @Scheduled(fixedDelayString = "${sdn.refresh-ms}")
    public void poll() {
        try {
            refresh();
        } catch (OnosException e) {
            log.warn("Topology refresh failed: {}", e.getMessage());
        }
    }

    /** Publish a complete snapshot atomically. The previous snapshot is for diagnostics only. */
    public synchronized Topology refresh() {
        Instant attempt = Instant.now();
        try {
            Topology topology = onos.topology();
            status = new Status(topology, attempt, null);
            return topology;
        } catch (OnosException e) {
            status = new Status(status.topology(), attempt, e.getMessage());
            throw e;
        }
    }
}
