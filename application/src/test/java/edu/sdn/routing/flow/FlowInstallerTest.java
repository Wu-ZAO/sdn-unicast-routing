package edu.sdn.routing.flow;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.sdn.routing.SdnProperties;
import edu.sdn.routing.onos.FlowEntry;
import edu.sdn.routing.onos.OnosClient;
import edu.sdn.routing.onos.OnosException;
import edu.sdn.routing.topology.Route.Rule;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class FlowInstallerTest {
    private static final String DEVICE = "of:0000000000000001";
    private final OnosClient onos = mock(OnosClient.class);
    private final FlowInstaller installer = new FlowInstaller(onos, new SdnProperties(
            URI.create("http://localhost"), "user", "password", "", 5000,
            Duration.ofSeconds(1), Duration.ofMillis(10)));
    private final Rule rule = new Rule(DEVICE, "1", "00:00:00:00:00:0A", "2");
    private final Rule reverse = new Rule(DEVICE, "2", "00:00:00:00:00:0B", "1");

    private FlowEntry entry(String appId, String state, int in, int out) throws Exception {
        var mapper = new ObjectMapper();
        var selector = mapper.readTree("""
                {"criteria":[{"type":"ETH_DST","mac":"00:00:00:00:00:0a"},{"type":"IN_PORT","port":%d}]}
                """.formatted(in));
        var treatment = mapper.readTree("""
                {"instructions":[{"type":"OUTPUT","port":%d}]}
                """.formatted(out));
        return new FlowEntry(DEVICE, "42", appId, state, FlowEntry.PRIORITY, "0", true, selector, treatment, 0);
    }

    @Test void identicalRuleIsReusedDespiteCaseOrderingAndNumericPorts() throws Exception {
        when(onos.flows()).thenReturn(List.of(entry(FlowEntry.APP_ID, "ADDED", 1, 2)));
        assertThat(installer.install(List.of(rule))).isEqualTo(new FlowInstaller.Result(0, 1, 1));
        verify(onos, never()).put(any());
        verify(onos, never()).remove(any(), any());
    }

    @Test void sameDestinationDifferentIngressDoesNotDeleteOldRule() throws Exception {
        var other = entry(FlowEntry.APP_ID, "ADDED", 3, 2);
        var expected = entry(FlowEntry.APP_ID, "ADDED", 1, 2);
        when(onos.flows()).thenReturn(List.of(other)).thenReturn(List.of(other, expected));
        assertThat(installer.install(List.of(rule)).written()).isEqualTo(1);
        verify(onos).put(rule);
        verify(onos, never()).remove(any(), any());
    }

    @Test void detectsForeignConflictBeforeAnyWrite() throws Exception {
        when(onos.flows()).thenReturn(List.of(entry("other.app", "ADDED", 1, 8)));
        assertThatThrownBy(() -> installer.install(List.of(reverse, rule))).isInstanceOf(OnosException.class);
        verify(onos, never()).put(any());
        verify(onos, never()).remove(any(), any());
    }

    @Test void abortedInstallationDeletesOnlyAcceptedNewRule() {
        when(onos.flows()).thenReturn(List.of());
        when(onos.put(rule)).thenReturn("77");
        when(onos.put(reverse)).thenThrow(new OnosException("upstream error"));
        assertThatThrownBy(() -> installer.install(List.of(rule, reverse))).hasMessage("upstream error");
        verify(onos).remove(DEVICE, "77");
        verify(onos, times(1)).remove(any(), any());
    }

    @Test void abortedUpdateRestoresPreviousOutput() throws Exception {
        when(onos.flows()).thenReturn(List.of(entry(FlowEntry.APP_ID, "ADDED", 1, 7)));
        when(onos.put(reverse)).thenThrow(new OnosException("upstream error"));
        assertThatThrownBy(() -> installer.install(List.of(rule, reverse))).hasMessage("upstream error");
        verify(onos).put(new Rule(DEVICE, "1", rule.dstMac(), "7"));
        verify(onos, never()).remove(any(), any());
    }

    @Test void aPendingAddIsNotConfirmation() throws Exception {
        when(onos.flows()).thenReturn(List.of()).thenReturn(List.of(entry(FlowEntry.APP_ID, "PENDING_ADD", 1, 2)));
        when(onos.put(rule)).thenReturn("42");
        assertThatThrownBy(() -> installer.install(List.of(rule))).hasMessageContaining("Timed out");
        verify(onos).remove(DEVICE, "42");
    }
}
