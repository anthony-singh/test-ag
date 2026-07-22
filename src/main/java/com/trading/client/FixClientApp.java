package com.trading.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import quickfix.*;
import quickfix.field.*;

public class FixClientApp extends MessageCracker implements Application {
    private static final Logger logger = LoggerFactory.getLogger(FixClientApp.class);

    private SessionID currentSessionId;

    public SessionID getCurrentSessionId() {
        return currentSessionId;
    }

    public boolean isConnected() {
        return currentSessionId != null && Session.lookupSession(currentSessionId).isLoggedOn();
    }

    @Override
    public void onCreate(SessionID sessionID) {
        logger.info("[FIX Client] Session created: {}", sessionID);
    }

    @Override
    public void onLogon(SessionID sessionID) {
        logger.info("[FIX Client] Session logged on: {}", sessionID);
        this.currentSessionId = sessionID;
    }

    @Override
    public void onLogout(SessionID sessionID) {
        logger.info("[FIX Client] Session logged out: {}", sessionID);
        this.currentSessionId = null;
    }

    @Override
    public void toAdmin(Message message, SessionID sessionID) {
    }

    @Override
    public void fromAdmin(Message message, SessionID sessionID) throws FieldNotFound, IncorrectDataFormat, IncorrectTagValue, RejectLogon {
    }

    @Override
    public void toApp(Message message, SessionID sessionID) throws DoNotSend {
    }

    @Override
    public void fromApp(Message message, SessionID sessionID) throws FieldNotFound, IncorrectDataFormat, IncorrectTagValue, UnsupportedMessageType {
        logger.info("[FIX Client] Received message from server: {}", message);
        try {
            crack(message, sessionID);
        } catch (UnsupportedMessageType e) {
            logger.warn("[FIX Client] Unsupported message type: {}", e.getMessage());
        }
    }

    // Handle incoming ExecutionReport from server
    public void onMessage(quickfix.fix44.ExecutionReport message, SessionID sessionID) throws FieldNotFound {
        char ordStatus = message.getOrdStatus().getValue();
        String clOrdId = message.getClOrdID().getValue();
        String symbol = message.getSymbol().getValue();
        double cumQty = message.getCumQty().getValue();
        double leavesQty = message.getLeavesQty().getValue();
        double avgPx = message.getAvgPx().getValue();

        String lastPxStr = message.isSetLastPx() ? String.format("%.2f", message.getLastPx().getValue()) : "N/A";
        String lastQtyStr = message.isSetLastQty() ? String.format("%.2f", message.getLastQty().getValue()) : "N/A";

        logger.info("=================== EXECUTION REPORT RECEIVED ===================");
        logger.info("ClOrdID: {}, Symbol: {}, Status: {}, AvgPx: {}, CumQty: {}, LeavesQty: {}",
                clOrdId, symbol, translateOrdStatus(ordStatus), avgPx, cumQty, leavesQty);
        if (message.isSetLastQty() && message.getLastQty().getValue() > 0) {
            logger.info("-> LAST TRADE MATCH: Qty={} @ Price=${}", lastQtyStr, lastPxStr);
        }
        if (message.isSetText()) {
            logger.info("-> Message Text: {}", message.getText().getValue());
        }
        logger.info("================================================================");
    }

    // Handle incoming OrderCancelReject from server
    public void onMessage(quickfix.fix44.OrderCancelReject message, SessionID sessionID) throws FieldNotFound {
        logger.warn("[FIX Client] OrderCancelReject received for ClOrdID={}: {}",
                message.getClOrdID().getValue(),
                message.isSetText() ? message.getText().getValue() : "Rejected");
    }

    private String translateOrdStatus(char status) {
        switch (status) {
            case OrdStatus.NEW: return "NEW (0)";
            case OrdStatus.PARTIALLY_FILLED: return "PARTIALLY FILLED (1)";
            case OrdStatus.FILLED: return "FILLED (2)";
            case OrdStatus.CANCELED: return "CANCELED (4)";
            case OrdStatus.REJECTED: return "REJECTED (8)";
            case OrdStatus.PENDING_NEW: return "PENDING NEW (A)";
            default: return "UNKNOWN (" + status + ")";
        }
    }

    public void sendNewOrderSingle(String symbol, char side, char ordType, double qty, double price, String clOrdId) {
        if (!isConnected()) {
            logger.error("[FIX Client] Cannot send order: Client is not logged on to FIX server!");
            return;
        }

        quickfix.fix44.NewOrderSingle order = new quickfix.fix44.NewOrderSingle(
                new ClOrdID(clOrdId),
                new Side(side),
                new TransactTime(),
                new OrdType(ordType)
        );

        order.set(new Symbol(symbol.toUpperCase()));
        order.set(new OrderQty(qty));
        if (ordType == OrdType.LIMIT) {
            order.set(new Price(price));
        }

        try {
            Session.sendToTarget(order, currentSessionId);
            logger.info("[FIX Client] Sent NewOrderSingle: ClOrdID={}, Symbol={}, Side={}, OrdType={}, Qty={}, Price={}",
                    clOrdId, symbol, side, ordType, qty, price);
        } catch (SessionNotFound e) {
            logger.error("[FIX Client] Session not found when sending order", e);
        }
    }

    public void sendOrderCancelRequest(String origClOrdId, String symbol, String clOrdId) {
        if (!isConnected()) {
            logger.error("[FIX Client] Cannot send cancel request: Client not logged on!");
            return;
        }

        quickfix.fix44.OrderCancelRequest cancelReq = new quickfix.fix44.OrderCancelRequest(
                new OrigClOrdID(origClOrdId),
                new ClOrdID(clOrdId),
                new Side(Side.BUY), // Required tag in FIX 4.4 cancel
                new TransactTime()
        );
        cancelReq.set(new Symbol(symbol.toUpperCase()));

        try {
            Session.sendToTarget(cancelReq, currentSessionId);
            logger.info("[FIX Client] Sent OrderCancelRequest: ClOrdID={}, OrigClOrdID={}, Symbol={}",
                    clOrdId, origClOrdId, symbol);
        } catch (SessionNotFound e) {
            logger.error("[FIX Client] Session not found when sending cancel request", e);
        }
    }
}
