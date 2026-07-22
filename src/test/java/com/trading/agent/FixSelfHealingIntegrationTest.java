package com.trading.agent;

import com.trading.client.FixClientApp;
import com.trading.engine.MatchingEngine;
import com.trading.fix.FixAcceptorApp;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import quickfix.*;

import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.*;

public class FixSelfHealingIntegrationTest {

    private MatchingEngine matchingEngine;
    private FixSessionAgent agent;
    private FixAcceptorApp acceptorApp;
    private Acceptor acceptor;
    private Initiator initiator;
    private FixClientApp clientApp;

    @BeforeEach
    public void setUp() throws Exception {
        matchingEngine = new MatchingEngine();
        agent = new FixSessionAgent();
        acceptorApp = new FixAcceptorApp(matchingEngine, agent);

        // Start Acceptor on test port 9878
        InputStream acceptorConfig = getClass().getClassLoader().getResourceAsStream("acceptor.cfg");
        SessionSettings acceptorSettings = new SessionSettings(acceptorConfig);
        acceptorSettings.setString("SocketAcceptPort", "9878");

        acceptor = new SocketAcceptor(
                acceptorApp,
                new MemoryStoreFactory(),
                acceptorSettings,
                new ScreenLogFactory(false, false, false, false),
                new DefaultMessageFactory()
        );
        acceptor.start();

        // Start Initiator connecting to port 9878
        InputStream initiatorConfig = getClass().getClassLoader().getResourceAsStream("initiator.cfg");
        SessionSettings initiatorSettings = new SessionSettings(initiatorConfig);
        initiatorSettings.setString("SocketConnectPort", "9878");

        clientApp = new FixClientApp();
        initiator = new SocketInitiator(
                clientApp,
                new MemoryStoreFactory(),
                initiatorSettings,
                new ScreenLogFactory(false, false, false, false),
                new DefaultMessageFactory()
        );
        initiator.start();

        // Wait for connection logon
        int retries = 0;
        while (!clientApp.isConnected() && retries < 25) {
            Thread.sleep(200);
            retries++;
        }
        assertTrue(clientApp.isConnected(), "FIX Client should log on to FIX Acceptor server");
    }

    @AfterEach
    public void tearDown() {
        if (initiator != null) initiator.stop();
        if (acceptor != null) acceptor.stop();
        if (agent != null) agent.stop();
    }

    @Test
    public void testManualApprovalModeSelfHealing() throws Exception {
        // Set Agent mode to MANUAL_APPROVAL
        agent.setMode(FixSessionAgent.AgentMode.MANUAL_APPROVAL);
        assertEquals(FixSessionAgent.AgentMode.MANUAL_APPROVAL, agent.getMode());

        SessionID clientSessionID = clientApp.getCurrentSessionId();
        assertNotNull(clientSessionID);

        // Synthetically simulate sequence mismatch
        boolean simulated = agent.simulateSequenceMismatch(null);
        assertTrue(simulated, "Sequence mismatch simulation should succeed");

        // Verify incident created with status PENDING_APPROVAL
        var incidents = agent.getIncidents();
        assertFalse(incidents.isEmpty(), "An incident should be logged by the Agent");

        SessionIncident pendingIncident = incidents.get(0);
        assertEquals(SessionIncident.Status.PENDING_APPROVAL, pendingIncident.getStatus(), "Incident should await manual approval");
        assertEquals(SessionIncident.Cause.SEQUENCE_TOO_LOW, pendingIncident.getCause());
        assertNotNull(pendingIncident.getProposedFix());

        // Execute manual approval
        boolean approved = agent.approveAndExecuteFix(pendingIncident.getId());
        assertTrue(approved, "Fix approval execution should return true");

        assertEquals(SessionIncident.Status.RESOLVED, pendingIncident.getStatus(), "Incident should be marked RESOLVED");
    }

    @Test
    public void testAutomaticSelfHealingSequenceMismatch() throws Exception {
        // Ensure Agent mode is AUTOMATIC
        agent.setMode(FixSessionAgent.AgentMode.AUTOMATIC);

        SessionID clientSessionID = clientApp.getCurrentSessionId();
        assertNotNull(clientSessionID);

        // Synthetically simulate sequence mismatch
        boolean simulated = agent.simulateSequenceMismatch(null);
        assertTrue(simulated);

        // In AUTOMATIC mode, agent immediately heals the session incident
        var incidents = agent.getIncidents();
        assertFalse(incidents.isEmpty());

        SessionIncident incident = incidents.get(0);
        assertEquals(SessionIncident.Status.RESOLVED, incident.getStatus(), "Incident should be auto-resolved");
        assertTrue(incident.getResolutionDetails().contains("resynchronized"), "Resolution details should mention resynchronization");
    }
}
