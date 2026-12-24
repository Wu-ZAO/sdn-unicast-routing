package edu.sdn.routing.topology;

import edu.sdn.routing.topology.Route.Hop;
import edu.sdn.routing.topology.Topology.*;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
public class RoutePlanner {
    public static final String DEVICE = "of:[0-9a-fA-F]{16}";
    public static final String MAC = "(?i)[0-9a-f][02468ace](:[0-9a-f]{2}){5}";
    private static final Pattern PORT = Pattern.compile("[1-9][0-9]{0,9}");

    public Route plan(Topology topology, String from, String to) {
        Host source = resolve(topology, from);
        Host target = resolve(topology, to);
        if (source.mac().equalsIgnoreCase(target.mac())) {
            throw new RouteException("Source and destination must be different hosts");
        }
        Set<String> online = topology.devices().stream().filter(Device::available)
                .map(Device::id).filter(id -> id != null && id.matches(DEVICE)).collect(Collectors.toSet());
        Location start = attachment(source, online);
        Location end = attachment(target, online);
        Map<String, List<Link>> graph = bidirectionalLinks(topology.links(), online);
        List<Link> path = shortestPath(graph, start.elementId(), end.elementId());

        List<Hop> hops = new ArrayList<>();
        String in = start.port();
        for (Link link : path) {
            hops.add(hop(link.src().device(), in, link.src().port()));
            in = link.dst().port();
        }
        hops.add(hop(end.elementId(), in, end.port()));
        return new Route(source, target, hops);
    }

    private Host resolve(Topology topology, String address) {
        List<Host> matches = topology.hosts().stream().filter(h -> h.matches(address)).toList();
        if (matches.isEmpty()) throw new RouteException("Host not discovered");
        if (matches.size() != 1) throw new RouteException("Ambiguous host address");
        Host host = matches.get(0);
        if (host.mac() == null || !host.mac().matches(MAC) || !(host.mac() + "/None").equalsIgnoreCase(host.id())
                || (host.vlan() != null && !"None".equalsIgnoreCase(host.vlan()))) {
            throw new RouteException("Only untagged unicast hosts are supported");
        }
        return host;
    }

    private Location attachment(Host host, Set<String> online) {
        if (host.locations().size() != 1) throw new RouteException("Host needs one unambiguous attachment");
        Location loc = host.locations().get(0);
        if (!online.contains(loc.elementId()) || !validPort(loc.port())) {
            throw new RouteException("Host attachment unavailable");
        }
        return loc;
    }

    private static boolean validPort(String port) {
        return port != null && PORT.matcher(port).matches() && Long.parseLong(port) < 0xffffff00L;
    }

    private Hop hop(String device, String in, String out) {
        if (in.equals(out)) throw new RouteException("Input and output ports coincide");
        return new Hop(device, in, out);
    }

    private Map<String, List<Link>> bidirectionalLinks(List<Link> links, Set<String> online) {
        Set<Link> active = links.stream()
                .filter(l -> "ACTIVE".equals(l.state()) && l.src() != null && l.dst() != null)
                .filter(l -> online.contains(l.src().device()) && online.contains(l.dst().device()))
                .filter(l -> validPort(l.src().port()) && validPort(l.dst().port()))
                .collect(Collectors.toSet());
        // Reverse rules swap ports, so the reverse link must use that exact physical port pair.
        return active.stream().filter(l -> active.contains(new Link(l.dst(), l.src(), "ACTIVE")))
                .sorted(Comparator.comparing((Link l) -> l.dst().device())
                        .thenComparingLong(l -> Long.parseLong(l.src().port()))
                        .thenComparingLong(l -> Long.parseLong(l.dst().port())))
                .collect(Collectors.groupingBy(l -> l.src().device()));
    }

    private List<Link> shortestPath(Map<String, List<Link>> graph, String start, String end) {
        Deque<String> queue = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        Map<String, Link> previous = new HashMap<>();
        queue.add(start);
        visited.add(start);
        while (!queue.isEmpty()) {
            String current = queue.remove();
            if (current.equals(end)) {
                LinkedList<Link> path = new LinkedList<>();
                while (!current.equals(start)) {
                    Link edge = previous.get(current);
                    path.addFirst(edge);
                    current = edge.src().device();
                }
                return path;
            }
            for (Link edge : graph.getOrDefault(current, List.of())) {
                String next = edge.dst().device();
                if (visited.add(next)) {
                    previous.put(next, edge);
                    queue.add(next);
                }
            }
        }
        throw new RouteException("No bidirectional path");
    }
}
