# Agentic FIX Session Monitoring & Self-Healing Tool - Walkthrough

We have designed, built, and verified an autonomous **Agentic FIX Session Supervisor** (`FixSessionAgent`) integrated into the QuickFIX/J trading engine. 

---

## 🌟 Key Features Implemented

1. **Real-Time Session & Sequence Monitoring**:
   - Monitors QuickFIX/J session states (`isLoggedOn()`), Expected `SenderSeqNum`, and Expected `TargetSeqNum`.
   - Intercepts FIX disconnects, Logout messages (`35=5`), Reject messages (`35=3`), and sequence desynchronization events.

2. **Autonomous Classifier & Diagnostic Engine**:
   - Classifies root causes:
     - `SEQUENCE_TOO_LOW`: Received sequence number lower than expected (out-of-band reset or client mismatch).
     - `SEQUENCE_GAP`: Sequence gap detected.
     - `NETWORK_DISCONNECT`: Socket error or missed heartbeat.
     - `LOGON_REJECTED`: Authentication or configuration mismatch.
   - Formulates diagnostic details and a specific proposed fix plan for each incident.

3. **Dual Operational Modes**:
   - **`AUTOMATIC` Mode**: Immediately resynchronizes sequence numbers in the session store (`setNextTargetMsgSeqNum`, `setNextSenderMsgSeqNum`, `reset()`) and re-establishes the FIX connection upon detecting an issue.
   - **`MANUAL_APPROVAL` Mode**: Creates an incident marked `PENDING_APPROVAL` with diagnostic details and proposed fix. Awaits operator approval via the Web UI before executing self-healing.

4. **Synthetic Error Generator (Web UI & REST API)**:
   - **⚡ Synthetic Sequence Mismatch Button**: Artificially offsets target sequence numbers to test detection and self-healing.
   - **🔌 Synthetic Network Drop Button**: Artificially drops TCP connections to test network reconnect workflows.
   - **REST Endpoints**:
     - `GET /api/agent/sessions`: Returns live session states, sequence numbers, incidents, and log stream.
     - `POST /api/agent/mode`: Toggles operational mode (`AUTOMATIC` vs `MANUAL_APPROVAL`).
     - `POST /api/agent/approve-fix`: Approves and executes fix for a pending incident.
     - `POST /api/agent/simulate-mismatch`: Injects synthetic sequence mismatch.
     - `POST /api/agent/simulate-network-drop`: Injects synthetic network drop.

5. **Web Dashboard UI (`index.html`)**:
   - Modern Agentic Panel featuring:
     - Live FIX Session State & Sequence Tracker.
     - Operational Mode Pill Toggle (`AUTOMATIC` vs `MANUAL APPROVAL`).
     - Synthetic Error Generator Toolbar.
     - Incidents Feed displaying `PENDING_APPROVAL` cards with **✅ Approve & Execute Self-Healing Fix** buttons.
     - Real-Time Terminal Log Stream.

---

## 🛠️ Code Changes Summary

- **`FixSessionAgent.java`**: Core supervisor, diagnostic classifier, self-healing action executor, mode manager, and synthetic error generator.
- **`SessionIncident.java`**: Incident domain model tracking causes, diagnostic reasoning, status (`PENDING_APPROVAL`, `RESOLVED`, `FAILED`), and resolution timestamps.
- **`FixAcceptorApp.java`**: Hooks `FixSessionAgent` into `onLogon`, `onLogout`, and `fromAdmin` callbacks.
- **`TradingEngineServer.java`**: Initializes `FixSessionAgent` and passes instance to `DashboardServer`.
- **`DashboardServer.java`**: Exposes `/api/agent/*` REST endpoints for session status, mode switching, fix approval, and synthetic error injection.
- **`index.html`**: Web UI with Agentic Panel, mode toggle, synthetic error controls, and interactive fix approval buttons.
- **`FixSelfHealingIntegrationTest.java`**: Integration test suite validating `AUTOMATIC` and `MANUAL_APPROVAL` modes over TCP/FIX.

---

## 🧪 Verification & Test Results

All Maven tests completed with **BUILD SUCCESS**:

```text
[INFO] -------------------------------------------------------
[INFO]  T E S T S
[INFO] -------------------------------------------------------
[INFO] Running com.trading.agent.FixSelfHealingIntegrationTest
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 5.885 s -- in com.trading.agent.FixSelfHealingIntegrationTest
[INFO] Running com.trading.fix.FixIntegrationTest
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.059 s -- in com.trading.fix.FixIntegrationTest
[INFO] Running com.trading.engine.OrderBookTest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.054 s -- in com.trading.engine.OrderBookTest
[INFO] 
[INFO] Results:
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0
[INFO] ------------------------------------------------------------------------
[INFO] BUILD SUCCESS
[INFO] ------------------------------------------------------------------------
```

---

## 🚀 How to Run and Test via Web UI

1. Start the Trading Engine Server:
   ```bash
   mvn compile exec:java -Dexec.mainClass="com.trading.TradingEngineServer"
   ```
2. Open `http://localhost:8080` in your web browser.
3. Observe the **Agentic Session Supervisor** card at the top.
4. Connect a FIX Client or run the test client:
   ```bash
   mvn test-compile exec:java -Dexec.mainClass="com.trading.client.TradingClientCLI"
   ```
5. Click **⚡ Synthetic Sequence Mismatch** on the UI.
   - In **Manual Approval** mode: observe the incident appear with status `PENDING_APPROVAL`. Click **✅ Approve & Execute Self-Healing Fix** to restore sequence alignment and re-establish the session.
   - Switch to **Automatic** mode: click **⚡ Synthetic Sequence Mismatch** to watch the agent automatically repair the session within milliseconds!
