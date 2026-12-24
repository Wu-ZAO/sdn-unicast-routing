package edu.sdn.routing.topology;

import edu.sdn.routing.topology.Topology.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

class RoutePlannerTest {
    private static final String S1 = "of:0000000000000001", S2 = "of:0000000000000002";
    private final RoutePlanner planner = new RoutePlanner();
    private final Host a = host(1, S1, "1");
    private final Host b = host(2, S2, "4");
    private final Endpoint x = new Endpoint(S1, "2");
    private final Endpoint y = new Endpoint(S2, "3");
    private final Link forward = new Link(x, y, "ACTIVE");
    private final Link reverse = new Link(y, x, "ACTIVE");

    private Host host(int index, String device, String port) {
        String mac = "00:00:00:00:00:0" + index;
        return new Host(mac + "/None", mac, "None", List.of("10.0.0." + index),
                List.of(new Location(device, port)));
    }

    private Topology graph(List<Host> hosts, Link... links) {
        return new Topology(Instant.now(), List.of(new Device(S1, true), new Device(S2, true)),
                List.of(links), hosts);
    }

    @Test void plansBothDirectionsUsingLocalPortNumbers() {
        var route = planner.plan(graph(List.of(a, b), reverse, forward), a.id(), "10.0.0.2");
        assertThat(route.hops()).containsExactly(new Route.Hop(S1, "1", "2"), new Route.Hop(S2, "3", "4"));
        assertThat(route.rules()).containsExactly(
                new Route.Rule(S2, "3", b.mac(), "4"), new Route.Rule(S1, "1", b.mac(), "2"),
                new Route.Rule(S1, "2", a.mac(), "1"), new Route.Rule(S2, "4", a.mac(), "3"));
    }

    @Test void singleSwitchRequiresNoInterSwitchLinks() {
        var local = host(2, S1, "4");
        assertThat(planner.plan(graph(List.of(a, local)), a.mac(), local.id()).hops())
                .containsExactly(new Route.Hop(S1, "1", "4"));
    }

    @Test void skipsHalfLinksAndInactiveReversePorts() {
        for (var topo : List.of(graph(List.of(a, b), forward),
                graph(List.of(a, b), forward, new Link(y, x, "INACTIVE")),
                graph(List.of(a, b), forward, new Link(y, new Endpoint(S1, "5"), "ACTIVE")))) {
            assertThatThrownBy(() -> planner.plan(topo, a.mac(), b.id())).isInstanceOf(RouteException.class);
        }
    }

    @Test void parallelLinkTieBreakIsNumericAndIndependentOfOnosOrder() {
        Endpoint port10 = new Endpoint(S1, "10");
        Endpoint port20 = new Endpoint(S2, "20");
        Topology topo = graph(List.of(a, b), new Link(port10, port20, "ACTIVE"),
                new Link(port20, port10, "ACTIVE"), reverse, forward);
        assertThat(planner.plan(topo, a.id(), b.id()).hops().get(0).outPort()).isEqualTo("2");
    }

    @Test void rejectsUnknownAmbiguousSameAndMultiHomedHosts() {
        Host duplicate = new Host("00:00:00:00:00:09/None", "00:00:00:00:00:09", "None",
                b.ipAddresses(), List.of(new Location(S2, "9")));
        var topo = graph(List.of(a, b, duplicate), forward, reverse);
        for (String target : List.of("10.0.0.9", "10.0.0.2", a.id())) {
            assertThatThrownBy(() -> planner.plan(topo, a.id(), target)).isInstanceOf(RouteException.class);
        }
        Host moved = new Host(b.id(), b.mac(), "None", b.ipAddresses(),
                List.of(new Location(S1, "5"), new Location(S2, "4")));
        assertThatThrownBy(() -> planner.plan(graph(List.of(a, moved), forward, reverse), a.id(), b.id()))
                .isInstanceOf(RouteException.class);
    }

    @Test void unavailableDeviceIsNotUsable() {
        var topo = new Topology(Instant.now(), List.of(new Device(S1, true), new Device(S2, false)),
                List.of(forward, reverse), List.of(a, b));
        assertThatThrownBy(() -> planner.plan(topo, a.id(), b.id())).isInstanceOf(RouteException.class);
    }
}
