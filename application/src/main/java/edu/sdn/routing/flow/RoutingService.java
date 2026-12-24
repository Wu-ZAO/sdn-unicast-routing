package edu.sdn.routing.flow;

import edu.sdn.routing.onos.FlowEntry;
import edu.sdn.routing.onos.OnosClient;
import edu.sdn.routing.topology.Route;
import edu.sdn.routing.topology.RouteException;
import edu.sdn.routing.topology.RoutePlanner;
import edu.sdn.routing.topology.TopologyService;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class RoutingService {
    private final TopologyService topologies;
    private final RoutePlanner planner;
    private final FlowInstaller installer;
    private final OnosClient onos;

    public RoutingService(TopologyService topologies, RoutePlanner planner, FlowInstaller installer, OnosClient onos) {
        this.topologies = topologies;
        this.planner = planner;
        this.installer = installer;
        this.onos = onos;
    }

    public record Plan(Route route, List<Route.Rule> rules) {}
    public record Installation(Plan plan, FlowInstaller.Result result) {}

    public Plan preview(String from, String to) {
        Route route = planner.plan(topologies.refresh(), from, to);
        return new Plan(route, route.rules());
    }

    // Serialize read/plan/write across both entry points. This lab uses a single application instance.
    public synchronized Installation apply(String from, String to) {
        return install(preview(from, to));
    }

    public synchronized Installation arp(String device, String port, String srcMac, String srcIp, String dstIp) {
        Plan plan = preview(srcMac, dstIp);
        Route route = plan.route();
        Route.Hop first = route.hops().get(0);
        if (!first.deviceId().equals(device) || !first.inPort().equals(port)
                || !route.source().ipAddresses().contains(srcIp) || srcIp.equals(dstIp)) {
            throw new RouteException("ARP sender does not match the discovered attachment");
        }
        return install(plan);
    }

    private Installation install(Plan plan) {
        return new Installation(plan, installer.install(plan.rules()));
    }

    public List<FlowEntry> flows() {
        return onos.flows().stream().filter(FlowEntry::owned).toList();
    }

    public synchronized void remove(String device, String id) {
        boolean owned = flows().stream().anyMatch(f -> device.equals(f.deviceId()) && id.equals(f.id()));
        if (!owned) throw new RouteException("No matching application flow");
        onos.remove(device, id);
    }
}
