package edu.sdn.routing.flow;

import edu.sdn.routing.SdnProperties;
import edu.sdn.routing.onos.FlowEntry;
import edu.sdn.routing.onos.OnosClient;
import edu.sdn.routing.onos.OnosException;
import edu.sdn.routing.topology.Route.Rule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Component
public class FlowInstaller {
    private static final Logger log = LoggerFactory.getLogger(FlowInstaller.class);
    private final OnosClient onos;
    private final Duration timeout;

    public FlowInstaller(OnosClient onos, SdnProperties settings) {
        this.onos = onos;
        this.timeout = settings.confirmationTimeout();
    }

    public record Result(int written, int reused, int confirmed) {}
    private record Change(Rule rule, Rule previous, String newId) {}

    public Result install(List<Rule> rules) {
        List<FlowEntry> before = onos.flows();
        List<Change> plan = new ArrayList<>();
        for (Rule rule : rules) {
            List<FlowEntry> matches = before.stream().filter(f -> f.sameKey(rule)).toList();
            if (matches.isEmpty()) {
                plan.add(new Change(rule, null, null));
                continue;
            }
            FlowEntry entry = matches.get(0);
            if (matches.size() != 1 || !entry.owned() || !entry.isPermanent() || entry.output() == null
                    || !"ADDED".equals(entry.state())) {
                throw new OnosException("Conflicting or pending rule on " + rule.deviceId());
            }
            if (!entry.confirms(rule)) {
                Rule previous = new Rule(rule.deviceId(), rule.inPort(), rule.dstMac(), entry.output());
                plan.add(new Change(rule, previous, null));
            }
        }

        List<Change> written = new ArrayList<>();
        try {
            for (Change change : plan) {
                // Same selector + priority replaces an output without deleting unrelated traffic first.
                String id = onos.put(change.rule());
                written.add(new Change(change.rule(), change.previous(), id));
            }
            if (!written.isEmpty()) confirm(rules);
            return new Result(written.size(), rules.size() - written.size(), rules.size());
        } catch (OnosException e) {
            rollback(written);
            throw e;
        }
    }

    private void confirm(List<Rule> rules) {
        long start = System.nanoTime();
        do {
            List<FlowEntry> actual = onos.flows();
            if (rules.stream().allMatch(r -> actual.stream().anyMatch(f -> f.confirms(r)))) return;
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new OnosException("Flow verification interrupted", e);
            }
        } while (System.nanoTime() - start < timeout.toNanos());
        throw new OnosException("Timed out waiting for ONOS ADDED state");
    }

    /** ONOS has no multi-switch transaction. Never clear the device or all rules for a MAC. */
    private void rollback(List<Change> written) {
        for (int i = written.size() - 1; i >= 0; i--) {
            Change change = written.get(i);
            try {
                if (change.previous() != null) {
                    onos.put(change.previous());
                } else if (change.newId() != null) {
                    onos.remove(change.rule().deviceId(), change.newId());
                } else {
                    log.warn("No ONOS Location; check for a residual rule: {}", change.rule());
                }
            } catch (OnosException e) {
                log.error("Rollback failed for {}: {}", change.rule(), e.getMessage());
            }
        }
    }
}
