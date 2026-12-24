package edu.sdn.routing.topology;

import edu.sdn.routing.topology.Topology.Host;

import java.util.ArrayList;
import java.util.List;

/** Hops are ordered from source to destination. Ports are local to the hop's switch. */
public record Route(Host source, Host destination, List<Hop> hops) {
    public Route {
        hops = List.copyOf(hops);
    }

    public record Hop(String deviceId, String inPort, String outPort) {}
    public record Rule(String deviceId, String inPort, String dstMac, String outPort) {}

    /** Install downstream switches first in each direction. */
    public List<Rule> rules() {
        List<Rule> rules = new ArrayList<>();
        for (int i = hops.size() - 1; i >= 0; i--) {
            Hop hop = hops.get(i);
            rules.add(new Rule(hop.deviceId(), hop.inPort(), destination.mac(), hop.outPort()));
        }
        for (Hop hop : hops) {
            rules.add(new Rule(hop.deviceId(), hop.outPort(), source.mac(), hop.inPort()));
        }
        return List.copyOf(rules);
    }
}
