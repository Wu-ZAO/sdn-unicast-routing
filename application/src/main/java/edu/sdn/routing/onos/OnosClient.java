package edu.sdn.routing.onos;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.sdn.routing.SdnProperties;
import edu.sdn.routing.topology.Route.Rule;
import edu.sdn.routing.topology.Topology;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

@Component
public class OnosClient {
    private final RestClient rest;
    private final ObjectMapper mapper;

    public OnosClient(RestClient.Builder builder, ObjectMapper mapper, SdnProperties settings) {
        this.mapper = mapper;
        // A bodyless DELETE must not be sent as an empty chunked upload to ONOS.
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(settings.requestTimeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(settings.requestTimeout());
        rest = builder.baseUrl(settings.onosUrl().toString()).requestFactory(factory)
                .defaultHeaders(h -> {
                    h.setBasicAuth(settings.username(), settings.password());
                    h.setAccept(List.of(MediaType.APPLICATION_JSON));
                }).build();
    }

    public Topology topology() {
        var devices = list("devices", Topology.Device.class);
        var links = list("links", Topology.Link.class);
        var hosts = list("hosts", Topology.Host.class);
        return new Topology(Instant.now(), devices, links, hosts);
    }

    public List<FlowEntry> flows() {
        return list("flows", FlowEntry.class);
    }

    private <T> List<T> list(String resource, Class<T> type) {
        return call("GET " + resource, () -> {
            JsonNode body = rest.get().uri("/" + resource).retrieve().body(JsonNode.class);
            if (body == null || !body.path(resource).isArray()) {
                throw new OnosException("Invalid ONOS " + resource + " response");
            }
            List<T> values = mapper.convertValue(body.path(resource),
                    mapper.getTypeFactory().constructCollectionType(List.class, type));
            if (values.contains(null)) throw new OnosException("Invalid ONOS " + resource + " element");
            return values;
        });
    }

    /** The Location header is the only ID we may use to undo a newly accepted POST. */
    public String put(Rule rule) {
        return call("POST flows", () -> {
            var response = rest.post().uri("/flows/{device}?appId={app}", rule.deviceId(), FlowEntry.APP_ID)
                    .contentType(MediaType.APPLICATION_JSON).body(FlowEntry.encode(rule))
                    .retrieve().toBodilessEntity();
            if (!response.getStatusCode().is2xxSuccessful()) throw new OnosException("ONOS rejected flow");
            URI location = response.getHeaders().getLocation();
            if (location == null) return null;
            String path = location.getPath();
            String id = path.substring(path.lastIndexOf('/') + 1);
            return id.matches("[0-9]+") ? id : null;
        });
    }

    public void remove(String deviceId, String flowId) {
        call("DELETE flows", () -> rest.delete().uri("/flows/{device}/{id}", deviceId, flowId)
                .accept(MediaType.ALL)
                .retrieve().toBodilessEntity());
    }

    private <T> T call(String operation, Supplier<T> task) {
        try {
            return task.get();
        } catch (RestClientResponseException e) {
            throw new OnosException("ONOS " + operation + " HTTP " + e.getStatusCode().value(), e);
        } catch (RestClientException | IllegalArgumentException e) {
            throw new OnosException("ONOS " + operation + " unavailable or invalid", e);
        }
    }
}
