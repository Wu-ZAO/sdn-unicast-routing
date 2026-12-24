package edu.sdn.routing.onos;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import edu.sdn.routing.SdnProperties;
import edu.sdn.routing.topology.Route.Rule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;

class OnosClientTest {
    private static final String DEVICE = "of:0000000000000001";
    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private OnosClient client;

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        URI url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/onos/v1");
        client = new OnosClient(RestClient.builder(), mapper, new SdnProperties(url, "u", "p", "", 5000,
                Duration.ofSeconds(3), Duration.ofSeconds(3)));
    }

    @AfterEach void stop() {
        server.stop(0);
    }

    @Test void postsTheSelectorAndExtractsTheLocationId() throws IOException {
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> uri = new AtomicReference<>();
        server.createContext("/onos/v1/flows/", exchange -> {
            URI request = exchange.getRequestURI();
            uri.set(exchange.getRequestMethod() + " " + request.getPath() + "?" + request.getQuery());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.getResponseHeaders().set("Location", "/onos/v1/flows/" + DEVICE + "/123");
            exchange.sendResponseHeaders(201, -1);
            exchange.close();
        });
        var rule = new Rule(DEVICE, "1", "00:00:00:00:00:02", "2");
        assertThat(client.put(rule)).isEqualTo("123");
        assertThat(uri.get()).isEqualTo("POST /onos/v1/flows/" + DEVICE + "?appId=" + FlowEntry.APP_ID);
        var json = mapper.readTree(body.get());
        assertThat(json.at("/selector/criteria/0/port").asText()).isEqualTo("1");
        assertThat(json.at("/selector/criteria/1/mac").asText()).isEqualTo(rule.dstMac());
        assertThat(json.at("/treatment/instructions/0/port").asText()).isEqualTo("2");
        assertThat(json.path("priority").asInt()).isEqualTo(40001);
    }

    @Test void deleteUsesBasicAuthAndNoChunkedBody() {
        AtomicReference<String> request = new AtomicReference<>();
        server.createContext("/onos/v1/flows/" + DEVICE + "/123", exchange -> {
            var headers = exchange.getRequestHeaders();
            request.set(exchange.getRequestMethod() + " " + headers.getFirst("Authorization") + " "
                    + headers.getFirst("Transfer-Encoding") + " " + exchange.getRequestBody().readAllBytes().length);
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        client.remove(DEVICE, "123");
        assertThat(request.get()).isEqualTo("DELETE Basic dTpw null 0");
    }

    @Test void malformedInventoryNeverBecomesAnEmptySuccessfulSnapshot() {
        server.createContext("/onos/v1/devices", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write("{}".getBytes(StandardCharsets.UTF_8));
            exchange.close();
        });
        assertThatThrownBy(client::topology).isInstanceOf(OnosException.class).hasMessageContaining("devices");
    }
}
