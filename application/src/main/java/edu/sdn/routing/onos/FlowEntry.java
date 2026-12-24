package edu.sdn.routing.onos;

import com.fasterxml.jackson.databind.JsonNode;
import edu.sdn.routing.topology.Route.Rule;

import java.util.List;
import java.util.Map;

/** Limit management to simple, permanent table-0 rules with exactly our two match fields. */
public record FlowEntry(String deviceId, String id, String appId, String state, int priority,
                        String tableId, boolean isPermanent, JsonNode selector, JsonNode treatment,
                        long packets) {
    public static final String APP_ID = "org.example.sdn.routing";
    public static final int PRIORITY = 40001;

    public boolean sameKey(Rule rule) {
        if (!rule.deviceId().equals(deviceId) || priority != PRIORITY
                || (tableId != null && !"0".equals(tableId)) || selector == null) return false;
        JsonNode criteria = selector.path("criteria");
        if (!criteria.isArray() || criteria.size() != 2) return false;
        boolean in = false;
        boolean mac = false;
        for (JsonNode criterion : criteria) {
            switch (criterion.path("type").asText()) {
                case "IN_PORT" -> in = rule.inPort().equals(criterion.path("port").asText());
                case "ETH_DST" -> mac = rule.dstMac().equalsIgnoreCase(criterion.path("mac").asText());
                default -> { return false; }
            }
        }
        return in && mac;
    }

    public boolean owned() {
        return APP_ID.equals(appId);
    }

    public String output() {
        if (treatment == null) return null;
        JsonNode actions = treatment.path("instructions");
        if (!actions.isArray() || actions.size() != 1
                || !"OUTPUT".equals(actions.get(0).path("type").asText())
                || treatment.path("deferred").size() != 0) return null;
        return actions.get(0).path("port").asText(null);
    }

    public boolean confirms(Rule rule) {
        return owned() && sameKey(rule) && isPermanent && "ADDED".equals(state) && rule.outPort().equals(output());
    }

    static Map<String, Object> encode(Rule rule) {
        return Map.of(
                "deviceId", rule.deviceId(), "priority", PRIORITY, "timeout", 0, "isPermanent", true,
                "selector", Map.of("criteria", List.of(
                        Map.of("type", "IN_PORT", "port", rule.inPort()),
                        Map.of("type", "ETH_DST", "mac", rule.dstMac()))),
                "treatment", Map.of("instructions", List.of(Map.of("type", "OUTPUT", "port", rule.outPort()))));
    }
}
