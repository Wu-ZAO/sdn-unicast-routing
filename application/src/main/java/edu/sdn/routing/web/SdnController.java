package edu.sdn.routing.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import edu.sdn.routing.flow.RoutingService;
import edu.sdn.routing.onos.FlowEntry;
import edu.sdn.routing.topology.RouteException;
import edu.sdn.routing.topology.RoutePlanner;
import edu.sdn.routing.topology.Topology;
import edu.sdn.routing.topology.TopologyService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class SdnController {
    private static final Logger log = LoggerFactory.getLogger(SdnController.class);
    private static final String OCTET = "(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])";
    private static final String IPV4 = OCTET + "([.]" + OCTET + "){3}";

    private final RoutingService routing;
    private final TopologyService topology;

    public SdnController(RoutingService routing, TopologyService topology) {
        this.routing = routing;
        this.topology = topology;
    }

    public record PathRequest(@NotBlank @Size(max = 80) String source,
                              @NotBlank @Size(max = 80) String destination) {}

    public record ArpReport(@NotNull @Pattern(regexp = RoutePlanner.DEVICE) String dpid,
                            @NotNull @Pattern(regexp = "[1-9][0-9]{0,9}") @Max(4294967039L) String port,
                            @JsonProperty("src_ip") @NotNull @Pattern(regexp = IPV4) String srcIp,
                            @JsonProperty("src_mac") @NotNull @Pattern(regexp = RoutePlanner.MAC) String srcMac,
                            @JsonProperty("dst_ip") @NotNull @Pattern(regexp = IPV4) String dstIp) {}

    @GetMapping("/topology")
    public Topology topology() {
        return topology.refresh();
    }

    @GetMapping("/status")
    public TopologyService.Status status() {
        return topology.status();
    }

    @GetMapping("/flows")
    public List<FlowEntry> flows() {
        return routing.flows();
    }

    @DeleteMapping("/flows/{device}/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable @Pattern(regexp = RoutePlanner.DEVICE) String device,
                       @PathVariable @Pattern(regexp = "[0-9]{1,20}") String id) {
        routing.remove(device, id);
    }

    @PostMapping("/paths/preview")
    public RoutingService.Plan preview(@Valid @RequestBody PathRequest request) {
        return routing.preview(request.source(), request.destination());
    }

    @PostMapping("/paths/apply")
    public RoutingService.Installation apply(@Valid @RequestBody PathRequest request) {
        return routing.apply(request.source(), request.destination());
    }

    @PostMapping("/report/arp")
    public Map<String, ?> arp(@Valid @RequestBody ArpReport request) {
        try {
            var installed = routing.arp(request.dpid(), request.port(), request.srcMac(), request.srcIp(), request.dstIp());
            log.info("ARP {} -> {}: {}", request.srcIp(), request.dstIp(), installed.result());
            return Map.of("action", "packet-out", "payload", Map.of(
                    "type", "ARP_REPLY", "dpid", request.dpid(), "port", request.port(),
                    "src_mac", installed.plan().route().destination().mac(), "src_ip", request.dstIp(),
                    "dst_mac", request.srcMac(), "dst_ip", request.srcIp()));
        } catch (RouteException e) {
            log.info("Skipping ARP {} -> {}: {}", request.srcIp(), request.dstIp(), e.getMessage());
            return Map.of("status", "success", "message", "No path or host found");
        }
    }
}
