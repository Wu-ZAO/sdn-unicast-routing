package edu.sdn.routing.topology;

import java.time.Instant;
import java.util.List;

/** One successful ONOS read cycle. Link directions and host attachments have different port semantics. */
public record Topology(Instant observedAt, List<Device> devices, List<Link> links, List<Host> hosts) {
    public Topology {
        devices = List.copyOf(devices);
        links = List.copyOf(links);
        hosts = List.copyOf(hosts);
    }

    public record Device(String id, boolean available) {}
    public record Endpoint(String device, String port) {}
    public record Location(String elementId, String port) {}
    public record Link(Endpoint src, Endpoint dst, String state) {}
    public record Host(String id, String mac, String vlan, List<String> ipAddresses, List<Location> locations) {
        public Host {
            ipAddresses = ipAddresses == null ? List.of() : List.copyOf(ipAddresses);
            locations = locations == null ? List.of() : List.copyOf(locations);
        }

        public boolean matches(String address) {
            return address.equalsIgnoreCase(id) || address.equalsIgnoreCase(mac) || ipAddresses.contains(address);
        }
    }
}
