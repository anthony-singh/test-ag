package com.trading.fix;

import com.trading.agent.FixSessionAgent;
import com.trading.engine.MatchingEngine;
import com.trading.engine.OrderBook;
import com.trading.model.Order;
import com.trading.model.OrderSide;
import com.trading.model.OrderStatus;
import com.trading.model.OrderType;
import com.trading.model.TradeExecution;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import quickfix.*;
import quickfix.field.*;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class FixAcceptorApp extends MessageCracker implements Application, OrderBook.TradeExecutionListener {
    private static final Logger logger = LoggerFactory.getLogger(FixAcceptorApp.class);

    private final MatchingEngine matchingEngine;
    private final Map<SessionID, SessionID> activeSessions = new ConcurrentHashMap<>();
    private FixSessionAgent agent;

    public FixAcceptorApp(MatchingEngine matchingEngine) {
        this(matchingEngine, null);
    }

    public FixAcceptorApp(MatchingEngine matchingEngine, FixSessionAgent agent) {
        this.matchingEngine = matchingEngine;
        this.agent = agent;
        this.matchingEngine.addGlobalListener(this);
    }

    public void setAgent(FixSessionAgent agent) {
        this.agent = agent;
    }

    public FixSessionAgent getAgent() {
        return agent;
    }

    @Override
    public void onCreate(SessionID sessionID) {
        logger.info("FIX Session created: {}", sessionID);
        if (agent != null) {
            agent.registerSession(sessionID);
        }
    }

    @Override
    public void onLogon(SessionID sessionID) {
        logger.info("FIX Session logged on: {}", sessionID);
        activeSessions.put(sessionID, sessionID);
        if (agent != null) {
            agent.registerSession(sessionID);
            agent.logAgentEvent("INFO", "FIX Session logged on successfully: " + sessionID);
        }
    }

    @Override
    public void onLogout(SessionID sessionID) {
        logger.info("FIX Session logged out: {}", sessionID);
        activeSessions.remove(sessionID);
        if (agent != null) {
            agent.onSessionDisconnectOrError(sessionID, "Session disconnect / logged out");
        }
    }

    @Override
    public void toAdmin(Message message, SessionID sessionID) {
        // Admin outgoing message callback
    }

    @Override
    public void fromAdmin(Message message, SessionID sessionID) throws FieldNotFound, IncorrectDataFormat, IncorrectTagValue, RejectLogon {
        try {
            String msgType = message.getHeader().getString(MsgType.FIELD);
            if (MsgType.LOGOUT.equals(msgType)) {
                String text = message.isSetField(Text.FIELD) ? message.getString(Text.FIELD) : "Logout received";
                logger.warn("Admin LOGOUT received for session {}: {}", sessionID, text);
                if (agent != null) {
                    agent.onSessionDisconnectOrError(sessionID, text);
                }
            } else if (MsgType.REJECT.equals(msgType)) {
                String text = message.isSetField(Text.FIELD) ? message.getString(Text.FIELD) : "Reject received";
                logger.warn("Admin REJECT received for session {}: {}", sessionID, text);
                if (agent != null) {
                    agent.onSessionDisconnectOrError(sessionID, text);
                }
            }
        } catch (Exception e) {
            logger.debug("Error inspecting fromAdmin message: {}", e.getMessage());
        }
    }

    @Override
    public void toApp(Message message, SessionID sessionID) throws DoNotSend {
        logger.debug("Sending FIX message to session {}: {}", sessionID, message);
    }

    @Override
    public void fromApp(Message message, SessionID sessionID) throws FieldNotFound, IncorrectDataFormat, IncorrectTagValue, UnsupportedMessageType {
        logger.info("Received FIX message from session {}: {}", sessionID, message);
        try {
            crack(message, sessionID);
        } catch (UnsupportedMessageType e) {
            logger.warn("Unsupported message type received: {}", e.getMessage());
            throw e;
        }
    }

    // FIX 4.4 NewOrderSingle Handler
    public void onMessage(quickfix.fix44.NewOrderSingle message, SessionID sessionID) throws FieldNotFound {
        processNewOrderSingle(
                message.getClOrdID().getValue(),
                message.getSymbol().getValue(),
                message.getSide().getValue(),
                message.getOrdType().getValue(),
                message.getOrderQty().getValue(),
                message.isSetPrice() ? message.getPrice().getValue() : 0.0,
                message.isSetAccount() ? message.getAccount().getValue() : "DEFAULT",
                sessionID
        );
    }

    // FIX 4.2 NewOrderSingle Handler
    public void onMessage(quickfix.fix42.NewOrderSingle message, SessionID sessionID) throws FieldNotFound {
        processNewOrderSingle(
                message.getClOrdID().getValue(),
                message.getSymbol().getValue(),
                message.getSide().getValue(),
                message.getOrdType().getValue(),
                message.getOrderQty().getValue(),
                message.isSetPrice() ? message.getPrice().getValue() : 0.0,
                message.isSetAccount() ? message.getAccount().getValue() : "DEFAULT",
                sessionID
        );
    }

    // FIX 4.4 OrderCancelRequest Handler
    public void onMessage(quickfix.fix44.OrderCancelRequest message, SessionID sessionID) throws FieldNotFound {
        processOrderCancelRequest(
                message.getClOrdID().getValue(),
                message.getOrigClOrdID().getValue(),
                message.getSymbol().getValue(),
                sessionID
        );
    }

    // FIX 4.2 OrderCancelRequest Handler
    public void onMessage(quickfix.fix42.OrderCancelRequest message, SessionID sessionID) throws FieldNotFound {
        processOrderCancelRequest(
                message.getClOrdID().getValue(),
                message.getOrigClOrdID().getValue(),
                message.getSymbol().getValue(),
                sessionID
        );
    }

    private void processNewOrderSingle(String clOrdId, String symbol, char sideChar, char ordTypeChar,
                                       double orderQty, double price, String account, SessionID sessionID) {
        logger.info("Processing NewOrderSingle: ClOrdID={}, Symbol={}, Side={}, OrdType={}, Qty={}, Price={}",
                clOrdId, symbol, sideChar, ordTypeChar, orderQty, price);

        try {
            OrderSide side = OrderSide.fromFixValue(sideChar);
            OrderType ordType = OrderType.fromFixValue(ordTypeChar);

            if (orderQty <= 0) {
                sendRejectExecutionReport(clOrdId, symbol, sideChar, "Order quantity must be positive", sessionID);
                return;
            }

            if (ordType == OrderType.LIMIT && price <= 0) {
                sendRejectExecutionReport(clOrdId, symbol, sideChar, "Limit order price must be positive", sessionID);
                return;
            }

            Order order = new Order(
                    clOrdId, symbol, side, ordType, price, orderQty, account,
                    sessionID.getSenderCompID(), sessionID.getTargetCompID()
            );

            // Send initial PENDING_NEW & NEW Execution Reports
            sendExecutionReport(order, ExecType.NEW, OrdStatus.NEW, 0.0, 0.0, sessionID);

            // Submit order to matching engine
            matchingEngine.submitOrder(order);

        } catch (IllegalArgumentException e) {
            sendRejectExecutionReport(clOrdId, symbol, sideChar, e.getMessage(), sessionID);
        } catch (Exception e) {
            logger.error("Error processing order", e);
            sendRejectExecutionReport(clOrdId, symbol, sideChar, "Internal engine error: " + e.getMessage(), sessionID);
        }
    }

    private void processOrderCancelRequest(String clOrdId, String origClOrdId, String symbol, SessionID sessionID) {
        logger.info("Processing OrderCancelRequest: ClOrdID={}, OrigClOrdID={}, Symbol={}", clOrdId, origClOrdId, symbol);
        boolean canceled = matchingEngine.cancelOrder(symbol, origClOrdId);
        if (!canceled) {
            // Send OrderCancelReject
            sendCancelReject(clOrdId, origClOrdId, sessionID);
        }
    }

    private void sendRejectExecutionReport(String clOrdId, String symbol, char sideChar, String reason, SessionID sessionID) {
        try {
            quickfix.fix44.ExecutionReport report = new quickfix.fix44.ExecutionReport(
                    new OrderID("REJ-" + System.currentTimeMillis()),
                    new ExecID("EXEC-REJ-" + System.currentTimeMillis()),
                    new ExecType(ExecType.REJECTED),
                    new OrdStatus(OrdStatus.REJECTED),
                    new Side(sideChar),
                    new LeavesQty(0.0),
                    new CumQty(0.0),
                    new AvgPx(0.0)
            );
            report.set(new ClOrdID(clOrdId));
            report.set(new Symbol(symbol));
            report.set(new Text(reason));

            Session.sendToTarget(report, sessionID);
        } catch (SessionNotFound e) {
            logger.error("Session not found when sending reject", e);
        }
    }

    private void sendCancelReject(String clOrdId, String origClOrdId, SessionID sessionID) {
        try {
            quickfix.fix44.OrderCancelReject reject = new quickfix.fix44.OrderCancelReject(
                    new OrderID("NONE"),
                    new ClOrdID(clOrdId),
                    new OrigClOrdID(origClOrdId),
                    new OrdStatus(OrdStatus.REJECTED),
                    new CxlRejResponseTo(CxlRejResponseTo.ORDER_CANCEL_REQUEST)
            );
            reject.set(new Text("Order not found or already filled"));
            Session.sendToTarget(reject, sessionID);
        } catch (SessionNotFound e) {
            logger.error("Session not found when sending cancel reject", e);
        }
    }

    private void sendExecutionReport(Order order, char execType, char ordStatus, double lastPx, double lastQty, SessionID sessionID) {
        try {
            quickfix.fix44.ExecutionReport report = new quickfix.fix44.ExecutionReport(
                    new OrderID(order.getOrderId()),
                    new ExecID("EXEC-" + System.currentTimeMillis()),
                    new ExecType(execType),
                    new OrdStatus(ordStatus),
                    new Side(order.getSide().getFixValue()),
                    new LeavesQty(order.getLeavesQuantity()),
                    new CumQty(order.getCumQuantity()),
                    new AvgPx(order.getAvgPrice())
            );
            report.set(new ClOrdID(order.getClOrdId()));
            report.set(new Symbol(order.getSymbol()));
            report.set(new Account(order.getAccount()));

            if (lastQty > 0) {
                report.set(new LastPx(lastPx));
                report.set(new LastQty(lastQty));
            }

            Session.sendToTarget(report, sessionID);
            logger.info("Sent ExecutionReport for Order {}: Status={}, ExecType={}, CumQty={}, LeavesQty={}",
                    order.getOrderId(), ordStatus, execType, order.getCumQuantity(), order.getLeavesQuantity());
        } catch (SessionNotFound e) {
            logger.warn("Cannot send ExecutionReport, session not found: {}", sessionID);
        }
    }

    @Override
    public void onTradeExecuted(TradeExecution trade) {
        // Send execution reports for buyer and seller if their sessions are active
        notifyOrderExecution(trade.getBuyOrder(), trade.getPrice(), trade.getQuantity());
        notifyOrderExecution(trade.getSellOrder(), trade.getPrice(), trade.getQuantity());
    }

    @Override
    public void onOrderStatusChanged(Order order) {
        // If order canceled or rejected, send status update to session
        if (order.getStatus() == OrderStatus.CANCELED) {
            notifyOrderExecution(order, 0.0, 0.0);
        }
    }

    private void notifyOrderExecution(Order order, double lastPx, double lastQty) {
        for (SessionID sessionID : activeSessions.keySet()) {
            if (sessionID.getSenderCompID().equals(order.getSessionTargetCompId()) ||
                sessionID.getTargetCompID().equals(order.getSessionSenderCompId())) {

                char execType;
                char ordStatus = order.getStatus().getFixValue();
                if (order.getStatus() == OrderStatus.FILLED || order.getStatus() == OrderStatus.PARTIALLY_FILLED) {
                    execType = ExecType.TRADE;
                } else if (order.getStatus() == OrderStatus.CANCELED) {
                    execType = ExecType.CANCELED;
                } else {
                    execType = ExecType.NEW;
                }

                sendExecutionReport(order, execType, ordStatus, lastPx, lastQty, sessionID);
            }
        }
    }
}
