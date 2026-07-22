package com.trading.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import quickfix.Session;
import quickfix.SessionID;
import quickfix.SessionNotFound;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class FixSessionAgent {
    private static final Logger logger = LoggerFactory.getLogger(FixSessionAgent.class);

    public enum AgentMode {
        AUTOMATIC,
        MANUAL_APPROVAL
    }

    private volatile AgentMode mode = AgentMode.AUTOMATIC;
    private final Map<String, SessionIncident> incidents = new ConcurrentHashMap<>();
    private final List<String> agentLogs = Collections.synchronizedList(new ArrayList<>());
    private final ScheduledExecutorService monitorExecutor = Executors.newSingleThreadScheduledExecutor();

    public FixSessionAgent() {
        logAgentEvent("INFO", "FixSessionAgent initialized in AUTOMATIC mode.");
        // Start background health & monitoring check every 3 seconds
        monitorExecutor.scheduleWithFixedDelay(this::periodicSessionCheck, 3, 3, TimeUnit.SECONDS);
    }

    public void stop() {
        monitorExecutor.shutdownNow();
    }

    public AgentMode getMode() {
        return mode;
    }

    public void setMode(AgentMode mode) {
        this.mode = mode;
        logAgentEvent("CONFIG", "Agent operational mode changed to: " + mode);
    }

    public List<String> getAgentLogs() {
        synchronized (agentLogs) {
            return new ArrayList<>(agentLogs);
        }
    }

    public List<SessionIncident> getIncidents() {
        List<SessionIncident> list = new ArrayList<>(incidents.values());
        list.sort(Comparator.comparingLong(SessionIncident::getTimestamp).reversed());
        return list;
    }

    public void logAgentEvent(String level, String message) {
        String logLine = String.format("[%tF %tT] [%s] %s", System.currentTimeMillis(), System.currentTimeMillis(), level, message);
        agentLogs.add(logLine);
        if (agentLogs.size() > 200) {
            agentLogs.remove(0);
        }
        logger.info("[AGENT] {}", message);
    }

    /**
     * Intercept admin logout or error messages to detect sequence mismatches or drops.
     */
    public void onSessionDisconnectOrError(SessionID sessionID, String reason) {
        logAgentEvent("WARN", "Disconnect/Error detected on session " + sessionID + ". Reason: " + reason);

        Session session = Session.lookupSession(sessionID);
        int expectedTarget = session != null ? session.getExpectedTargetNum() : 1;
        int expectedSender = session != null ? session.getExpectedSenderNum() : 1;
        int actualReceived = extractSequenceNumFromReason(reason);

        SessionIncident.Cause cause = classifyCause(reason);
        String diagnostic = buildDiagnosticMessage(cause, sessionID, reason, expectedSender, expectedTarget, actualReceived);
        String proposedFix = buildProposedFix(cause, sessionID, expectedSender, expectedTarget, actualReceived);

        SessionIncident incident = new SessionIncident(
                sessionID.toString(),
                cause,
                diagnostic,
                proposedFix,
                expectedTarget,
                expectedSender,
                actualReceived,
                mode == AgentMode.AUTOMATIC ? SessionIncident.Status.RESOLVING : SessionIncident.Status.PENDING_APPROVAL
        );

        incidents.put(incident.getId(), incident);
        logAgentEvent("DIAGNOSTIC", "Incident Created [" + incident.getId() + "] - Cause: " + cause + " | " + diagnostic);

        if (mode == AgentMode.AUTOMATIC) {
            logAgentEvent("ACTION", "Auto-Healing initiated for incident " + incident.getId());
            executeSelfHealing(incident);
        } else {
            logAgentEvent("WAITING", "Incident " + incident.getId() + " requires MANUAL APPROVAL from Dashboard UI.");
        }
    }

    /**
     * Executes repair for an incident after manual approval or automatically.
     */
    public boolean approveAndExecuteFix(String incidentId) {
        SessionIncident incident = incidents.get(incidentId);
        if (incident == null) {
            logAgentEvent("ERROR", "Cannot approve fix: Incident ID " + incidentId + " not found.");
            return false;
        }

        if (incident.getStatus() == SessionIncident.Status.RESOLVED) {
            logAgentEvent("INFO", "Incident " + incidentId + " is already resolved.");
            return true;
        }

        logAgentEvent("APPROVAL", "Manual approval received for incident " + incidentId + ". Executing self-healing...");
        incident.setStatus(SessionIncident.Status.RESOLVING);
        return executeSelfHealing(incident);
    }

    private boolean executeSelfHealing(SessionIncident incident) {
        SessionID sessionID = parseSessionID(incident.getSessionId());
        Session session = sessionID != null ? Session.lookupSession(sessionID) : null;

        if (session == null) {
            incident.markFailed("Session lookup failed: Session " + incident.getSessionId() + " not registered.");
            logAgentEvent("ERROR", "Healing failed: Session " + incident.getSessionId() + " not found.");
            return false;
        }

        try {
            switch (incident.getCause()) {
                case SEQUENCE_TOO_LOW:
                case SEQUENCE_GAP:
                    // Resynchronize sequence numbers in QuickFIX/J session store
                    logAgentEvent("HEAL", "Resynchronizing FIX sequence numbers for session " + sessionID);
                    
                    // Reset or increment target/sender sequence numbers to align
                    if (incident.getActualReceivedSeqNum() > 0) {
                        session.setNextTargetMsgSeqNum(incident.getActualReceivedSeqNum() + 1);
                    } else {
                        // Reset session sequence numbers to 1 if desynchronized severely
                        session.reset();
                    }
                    
                    logAgentEvent("HEAL", "Sequence resync complete. New Expected TargetSeqNum: " 
                            + session.getExpectedTargetNum() + ", SenderSeqNum: " + session.getExpectedSenderNum());

                    // Re-initiate session logon if initiator, or await next client logon if acceptor
                    try {
                        session.logon();
                    } catch (Exception e) {
                        // Acceptors will accept incoming connection on next logon attempt
                        logger.debug("Session logon trigger: {}", e.getMessage());
                    }

                    incident.markResolved("Sequence numbers successfully resynchronized to Target=" 
                            + session.getExpectedTargetNum() + ", Sender=" + session.getExpectedSenderNum());
                    logAgentEvent("SUCCESS", "Incident " + incident.getId() + " RESOLVED successfully!");
                    return true;

                case NETWORK_DISCONNECT:
                    logAgentEvent("HEAL", "Triggering session network reconnect for " + sessionID);
                    try {
                        session.logon();
                    } catch (Exception e) {
                        logger.debug("Socket reconnect triggered");
                    }
                    incident.markResolved("Session logon trigger dispatched after network drop.");
                    logAgentEvent("SUCCESS", "Incident " + incident.getId() + " RESOLVED!");
                    return true;

                default:
                    logAgentEvent("HEAL", "Performing default session reset & logon for " + sessionID);
                    session.reset();
                    try { session.logon(); } catch (Exception ignored) {}
                    incident.markResolved("Session reset and logon re-initiated.");
                    logAgentEvent("SUCCESS", "Incident " + incident.getId() + " RESOLVED!");
                    return true;
            }

        } catch (IOException e) {
            String err = "IOException during self-healing sequence reset: " + e.getMessage();
            incident.markFailed(err);
            logAgentEvent("ERROR", "Healing failed for " + incident.getId() + ": " + err);
            return false;
        } catch (Exception e) {
            String err = "Error executing self-healing: " + e.getMessage();
            incident.markFailed(err);
            logAgentEvent("ERROR", "Healing failed for " + incident.getId() + ": " + err);
            return false;
        }
    }

    /**
     * Synthetically injects a sequence mismatch error on a session for testing.
     */
    public boolean simulateSequenceMismatch(String sessionIdStr) {
        SessionID sessionID = parseSessionID(sessionIdStr);
        if (sessionID == null) {
            // Find first active session if not specified
            sessionID = getFirstActiveSessionID();
        }

        if (sessionID == null) {
            logAgentEvent("ERROR", "Cannot simulate mismatch: No active FIX sessions found.");
            return false;
        }

        Session session = Session.lookupSession(sessionID);
        if (session == null) {
            logAgentEvent("ERROR", "Session not found for simulation: " + sessionIdStr);
            return false;
        }

        try {
            int currentTarget = session.getExpectedTargetNum();
            int corruptedTarget = currentTarget + 50; // Artificially advance expected target by +50

            logAgentEvent("SIMULATION", "⚡ Synthetic Sequence Mismatch injected! Modifying expected TargetSeqNum from "
                    + currentTarget + " to " + corruptedTarget + " for session " + sessionID);

            session.setNextTargetMsgSeqNum(corruptedTarget);

            // Disconnect session to force reconnect with mismatch
            session.disconnect("Synthetic sequence mismatch simulation test", false);

            // Trigger diagnostic pipeline
            onSessionDisconnectOrError(sessionID, "MsgSeqNum too low, expecting " + corruptedTarget + " but received " + currentTarget);
            return true;
        } catch (Exception e) {
            logAgentEvent("ERROR", "Failed to simulate sequence mismatch: " + e.getMessage());
            return false;
        }
    }

    /**
     * Synthetically injects a network drop on a session for testing.
     */
    public boolean simulateNetworkDrop(String sessionIdStr) {
        SessionID sessionID = parseSessionID(sessionIdStr);
        if (sessionID == null) {
            sessionID = getFirstActiveSessionID();
        }

        if (sessionID == null) {
            logAgentEvent("ERROR", "Cannot simulate network drop: No active FIX sessions found.");
            return false;
        }

        Session session = Session.lookupSession(sessionID);
        if (session == null) return false;

        try {
            logAgentEvent("SIMULATION", "🔌 Synthetic Network Drop injected! Disconnecting socket for session " + sessionID);
            session.disconnect("Synthetic network drop simulation test", false);
            onSessionDisconnectOrError(sessionID, "Socket connection dropped unexpectedly (Network Error / Heartbeat Timeout)");
            return true;
        } catch (Exception e) {
            logAgentEvent("ERROR", "Failed to simulate network drop: " + e.getMessage());
            return false;
        }
    }

    private final Set<SessionID> trackedSessions = ConcurrentHashMap.newKeySet();

    public void registerSession(SessionID sessionID) {
        if (sessionID != null) {
            trackedSessions.add(sessionID);
            logAgentEvent("INFO", "Registered session with agent: " + sessionID);
        }
    }

    private Collection<SessionID> getAllSessions() {
        return new HashSet<>(trackedSessions);
    }

    private void periodicSessionCheck() {
        for (SessionID sessionID : getAllSessions()) {
            Session session = Session.lookupSession(sessionID);
            if (session != null && !session.isLoggedOn()) {
                // Check if there is an unhandled disconnect
                boolean hasActiveIncident = incidents.values().stream()
                        .anyMatch(i -> i.getSessionId().equals(sessionID.toString()) &&
                                (i.getStatus() == SessionIncident.Status.OPEN || i.getStatus() == SessionIncident.Status.PENDING_APPROVAL));

                if (!hasActiveIncident) {
                    logger.debug("Background check detected logged-off session {}", sessionID);
                }
            }
        }
    }

    public Map<String, Object> getSessionHealthSnapshot() {
        Map<String, Object> snapshot = new HashMap<>();
        List<Map<String, Object>> sessionList = new ArrayList<>();

        for (SessionID sessionID : getAllSessions()) {
            Session session = Session.lookupSession(sessionID);
            Map<String, Object> sMap = new HashMap<>();
            sMap.put("sessionId", sessionID.toString());
            sMap.put("senderCompId", sessionID.getSenderCompID());
            sMap.put("targetCompId", sessionID.getTargetCompID());
            sMap.put("isLoggedOn", session != null && session.isLoggedOn());
            sMap.put("expectedSenderSeqNum", session != null ? session.getExpectedSenderNum() : 0);
            sMap.put("expectedTargetSeqNum", session != null ? session.getExpectedTargetNum() : 0);

            String health = "HEALTHY";
            if (session == null || !session.isLoggedOn()) {
                boolean pending = incidents.values().stream()
                        .anyMatch(i -> i.getSessionId().equals(sessionID.toString()) && i.getStatus() == SessionIncident.Status.PENDING_APPROVAL);
                health = pending ? "PENDING_APPROVAL" : "DISCONNECTED";
            }
            sMap.put("healthStatus", health);
            sessionList.add(sMap);
        }

        snapshot.put("mode", mode.name());
        snapshot.put("sessions", sessionList);
        snapshot.put("incidents", getIncidents());
        snapshot.put("logs", getAgentLogs());
        return snapshot;
    }

    private SessionID getFirstActiveSessionID() {
        Collection<SessionID> sessions = getAllSessions();
        return sessions.isEmpty() ? null : sessions.iterator().next();
    }

    private SessionID parseSessionID(String str) {
        if (str == null || str.isEmpty()) return null;
        for (SessionID sid : getAllSessions()) {
            if (sid.toString().equalsIgnoreCase(str)) return sid;
        }
        return null;
    }

    private SessionIncident.Cause classifyCause(String reason) {
        if (reason == null) return SessionIncident.Cause.UNKNOWN;
        String r = reason.toLowerCase();
        if (r.contains("too low") || r.contains("seqnum") || r.contains("sequence mismatch") || r.contains("mismatch")) {
            return SessionIncident.Cause.SEQUENCE_TOO_LOW;
        } else if (r.contains("too high") || r.contains("gap")) {
            return SessionIncident.Cause.SEQUENCE_GAP;
        } else if (r.contains("network") || r.contains("socket") || r.contains("heartbeat") || r.contains("dropped") || r.contains("disconnect")) {
            return SessionIncident.Cause.NETWORK_DISCONNECT;
        } else if (r.contains("reject") || r.contains("auth") || r.contains("password")) {
            return SessionIncident.Cause.LOGON_REJECTED;
        }
        return SessionIncident.Cause.SEQUENCE_TOO_LOW; // Default fallback for QuickFIX disconnects during logon mismatch
    }

    private String buildDiagnosticMessage(SessionIncident.Cause cause, SessionID sessionID, String reason, int sender, int target, int actual) {
        switch (cause) {
            case SEQUENCE_TOO_LOW:
                return String.format("Sequence Number Desynchronization: FIX Session [%s] received sequence number out of sync with expected TargetSeqNum=%d (Reason: %s)",
                        sessionID, target, reason);
            case SEQUENCE_GAP:
                return String.format("Sequence Gap Detected on [%s]: Expected TargetSeqNum=%d, Received actual=%d", sessionID, target, actual);
            case NETWORK_DISCONNECT:
                return String.format("Network Transport Error on [%s]: Connection dropped or heartbeat timeout. Reason: %s", sessionID, reason);
            default:
                return String.format("Session Disconnect Event on [%s]: %s", sessionID, reason);
        }
    }

    private String buildProposedFix(SessionIncident.Cause cause, SessionID sessionID, int sender, int target, int actual) {
        switch (cause) {
            case SEQUENCE_TOO_LOW:
            case SEQUENCE_GAP:
                return String.format("Resynchronize sequence store for session [%s]: Reset Expected TargetSeqNum to %d (or reset session sequence counters) and re-establish FIX Logon.",
                        sessionID, actual > 0 ? actual + 1 : 1);
            case NETWORK_DISCONNECT:
                return String.format("Re-establish TCP Socket Connection and send FIX Logon (35=A) with current sequence counters for session [%s].", sessionID);
            default:
                return String.format("Reset QuickFIX session store state and re-initiate FIX Logon for session [%s].", sessionID);
        }
    }

    private int extractSequenceNumFromReason(String reason) {
        if (reason == null) return -1;
        Pattern p = Pattern.compile("(?i)(?:expecting|expected|seqnum\\=)\\s*(\\d+)");
        Matcher m = p.matcher(reason);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
        }
        return -1;
    }
}
