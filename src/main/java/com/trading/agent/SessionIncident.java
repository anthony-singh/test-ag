package com.trading.agent;

import quickfix.SessionID;

import java.time.Instant;
import java.util.UUID;

public class SessionIncident {

    public enum Status {
        OPEN,
        PENDING_APPROVAL,
        RESOLVING,
        RESOLVED,
        FAILED
    }

    public enum Cause {
        SEQUENCE_TOO_LOW,
        SEQUENCE_GAP,
        NETWORK_DISCONNECT,
        LOGON_REJECTED,
        UNKNOWN
    }

    private final String id;
    private final String sessionId;
    private final long timestamp;
    private final Cause cause;
    private final String diagnosticDetails;
    private final String proposedFix;
    private Status status;
    private String resolutionDetails;
    private long resolvedTimestamp;
    private final int expectedTargetSeqNum;
    private final int expectedSenderSeqNum;
    private final int actualReceivedSeqNum;

    public SessionIncident(String sessionId, Cause cause, String diagnosticDetails, String proposedFix,
                           int expectedTargetSeqNum, int expectedSenderSeqNum, int actualReceivedSeqNum, Status initialStatus) {
        this.id = "INC-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        this.sessionId = sessionId;
        this.timestamp = System.currentTimeMillis();
        this.cause = cause;
        this.diagnosticDetails = diagnosticDetails;
        this.proposedFix = proposedFix;
        this.expectedTargetSeqNum = expectedTargetSeqNum;
        this.expectedSenderSeqNum = expectedSenderSeqNum;
        this.actualReceivedSeqNum = actualReceivedSeqNum;
        this.status = initialStatus;
    }

    public String getId() {
        return id;
    }

    public String getSessionId() {
        return sessionId;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public Cause getCause() {
        return cause;
    }

    public String getDiagnosticDetails() {
        return diagnosticDetails;
    }

    public String getProposedFix() {
        return proposedFix;
    }

    public Status getStatus() {
        return status;
    }

    public void setStatus(Status status) {
        this.status = status;
    }

    public String getResolutionDetails() {
        return resolutionDetails;
    }

    public void markResolved(String resolutionDetails) {
        this.status = Status.RESOLVED;
        this.resolutionDetails = resolutionDetails;
        this.resolvedTimestamp = System.currentTimeMillis();
    }

    public void markFailed(String failureReason) {
        this.status = Status.FAILED;
        this.resolutionDetails = failureReason;
        this.resolvedTimestamp = System.currentTimeMillis();
    }

    public long getResolvedTimestamp() {
        return resolvedTimestamp;
    }

    public int getExpectedTargetSeqNum() {
        return expectedTargetSeqNum;
    }

    public int getExpectedSenderSeqNum() {
        return expectedSenderSeqNum;
    }

    public int getActualReceivedSeqNum() {
        return actualReceivedSeqNum;
    }
}
