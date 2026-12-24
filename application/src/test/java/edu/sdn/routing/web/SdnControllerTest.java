package edu.sdn.routing.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.sdn.routing.onos.FlowEntry;
import edu.sdn.routing.onos.OnosClient;
import edu.sdn.routing.onos.OnosException;
import edu.sdn.routing.topology.Topology;
import edu.sdn.routing.topology.Topology.*;
import edu.sdn.routing.topology.TopologyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"sdn.token=test-only", "sdn.refresh-ms=3600000"})
@AutoConfigureMockMvc
class SdnControllerTest {
    private static final String DEVICE = "of:0000000000000001";
    private static final String A = "00:00:00:00:00:01", B = "00:00:00:00:00:02";
    private static final String ARP = """
            {"dpid":"of:0000000000000001","port":"1","src_mac":"00:00:00:00:00:01",
             "src_ip":"10.0.0.1","dst_ip":"10.0.0.2"}
            """;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired TopologyService topologies;
    @MockitoBean OnosClient onos;

    @BeforeEach void setup() {
        Host source = new Host(A + "/None", A, "None", List.of("10.0.0.1"), List.of(new Location(DEVICE, "1")));
        Host target = new Host(B + "/None", B, "None", List.of("10.0.0.2"), List.of(new Location(DEVICE, "2")));
        when(onos.topology()).thenReturn(new Topology(Instant.now(), List.of(new Device(DEVICE, true)),
                List.of(), List.of(source, target)));
        when(onos.flows()).thenReturn(List.of());
    }

    private ResultActions report(String body) throws Exception {
        return mvc.perform(post("/api/report/arp").contentType(MediaType.APPLICATION_JSON)
                .header("X-SDN-Token", "test-only").content(body));
    }

    private FlowEntry flow(String mac, String in, String out) {
        return new FlowEntry(DEVICE, in, FlowEntry.APP_ID, "ADDED", FlowEntry.PRIORITY, "0", true,
                mapper.valueToTree(Map.of("criteria", List.of(
                        Map.of("type", "IN_PORT", "port", in), Map.of("type", "ETH_DST", "mac", mac)))),
                mapper.valueToTree(Map.of("instructions", List.of(Map.of("type", "OUTPUT", "port", out)))), 0);
    }

    @Test void arpReplyReversesAddressesAfterFlowConfirmation() throws Exception {
        when(onos.flows()).thenReturn(List.of()).thenReturn(List.of(flow(B, "1", "2"), flow(A, "2", "1")));
        report(ARP).andExpect(status().isOk()).andExpect(content().json("""
                {"action":"packet-out","payload":{"type":"ARP_REPLY","dpid":"of:0000000000000001","port":"1",
                 "src_ip":"10.0.0.2","src_mac":"00:00:00:00:00:02","dst_ip":"10.0.0.1","dst_mac":"00:00:00:00:00:01"}}
                """, org.springframework.test.json.JsonCompareMode.STRICT));
        verify(onos, times(2)).put(any());
    }

    @Test void unknownTargetAndInconsistentSourceNeverTriggerPacketOut() throws Exception {
        for (String body : List.of(ARP.replace("10.0.0.2", "10.0.0.9"), ARP.replace("10.0.0.1", "10.0.0.9"),
                ARP.replace("\"port\":\"1\"", "\"port\":\"2\""), ARP.replace("of:0000000000000001", "of:0000000000000002"))) {
            report(body).andExpect(status().isOk()).andExpect(jsonPath("$.action").doesNotExist());
        }
        verify(onos, never()).put(any());
    }

    @Test void malformedFieldsReturn400() throws Exception {
        for (String body : List.of("{}", "{", ARP.replace("10.0.0.2", "10.0.0.256"), ARP.replace(A, "bad"),
                ARP.replace("\"port\":\"1\"", "\"port\":\"0\""))) {
            report(body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.action").doesNotExist());
        }
        verify(onos, never()).put(any());
    }

    @Test void failedWriteReturns502WithoutReply() throws Exception {
        when(onos.put(any())).thenThrow(new OnosException("write failed"));
        report(ARP).andExpect(status().isBadGateway()).andExpect(jsonPath("$.action").doesNotExist());
    }

    @Test void previousSnapshotRemainsVisibleButCannotAuthorizeNewWrites() throws Exception {
        Topology last = topologies.refresh();
        when(onos.topology()).thenThrow(new OnosException("offline"));
        report(ARP).andExpect(status().isBadGateway()).andExpect(jsonPath("$.action").doesNotExist());
        assertThat(topologies.status().topology()).isSameAs(last);
        assertThat(topologies.status().error()).isEqualTo("offline");
        verify(onos, never()).put(any());
    }

    @Test void tokenRequiredWhenConfigured() throws Exception {
        mvc.perform(post("/api/report/arp").contentType(MediaType.APPLICATION_JSON).content(ARP))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/topology").header("X-SDN-Token", "wrong")).andExpect(status().isUnauthorized());
    }

    @Test void previewAndRefusedDeleteDoNotWrite() throws Exception {
        mvc.perform(post("/api/paths/preview").contentType(MediaType.APPLICATION_JSON)
                        .header("X-SDN-Token", "test-only")
                        .content("{\"source\":\"10.0.0.1\",\"destination\":\"10.0.0.2\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rules.length()").value(2));
        mvc.perform(delete("/api/flows/" + DEVICE + "/77").header("X-SDN-Token", "test-only"))
                .andExpect(status().isUnprocessableEntity());
        verify(onos, never()).put(any());
        verify(onos, never()).remove(any(), any());
    }
}
