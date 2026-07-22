package com.trading.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trading.engine.MatchingEngine;
import com.trading.model.Order;
import com.trading.model.OrderSide;
import com.trading.model.OrderType;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;

import com.trading.agent.FixSessionAgent;

public class DashboardServer {
    private static final Logger logger = LoggerFactory.getLogger(DashboardServer.class);

    private final int port;
    private final MatchingEngine matchingEngine;
    private final FixSessionAgent agent;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;

    public DashboardServer(int port, MatchingEngine matchingEngine) {
        this(port, matchingEngine, null);
    }

    public DashboardServer(int port, MatchingEngine matchingEngine, FixSessionAgent agent) {
        this.port = port;
        this.matchingEngine = matchingEngine;
        this.agent = agent != null ? agent : new FixSessionAgent();
    }

    public void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(port), 0);

        server.createContext("/", new StaticFileHandler());
        server.createContext("/api/orderbook", new OrderBookHandler());
        server.createContext("/api/trades", new TradesHandler());
        server.createContext("/api/order", new SubmitOrderHandler());

        // Agentic Session Supervisor Endpoints
        server.createContext("/api/agent/sessions", new AgentSessionsHandler());
        server.createContext("/api/agent/mode", new AgentModeHandler());
        server.createContext("/api/agent/approve-fix", new AgentApproveFixHandler());
        server.createContext("/api/agent/simulate-mismatch", new AgentSimulateMismatchHandler());
        server.createContext("/api/agent/simulate-network-drop", new AgentSimulateNetworkDropHandler());

        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        logger.info("Web Dashboard Server started on http://localhost:{}", port);
    }

    public void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private class StaticFileHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) {
            try {
                InputStream is = getClass().getResourceAsStream("/web/index.html");
                if (is == null) {
                    String err = "Dashboard template not found";
                    exchange.sendResponseHeaders(404, err.length());
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(err.getBytes());
                    }
                    return;
                }
                byte[] bytes = is.readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(bytes);
                }
            } catch (Exception e) {
                logger.error("Error serving web dashboard static file", e);
            }
        }
    }

    private class OrderBookHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) {
            try {
                Map<String, Map<String, Object>> snapshots = matchingEngine.getAllDepthSnapshots();
                byte[] json = objectMapper.writeValueAsBytes(snapshots);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                exchange.sendResponseHeaders(200, json.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(json);
                }
            } catch (Exception e) {
                logger.error("Error serving orderbook API", e);
            }
        }
    }

    private class TradesHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) {
            try {
                var trades = matchingEngine.getRecentTrades();
                List<Map<String, Object>> tradeList = new ArrayList<>();
                for (var t : trades) {
                    Map<String, Object> map = new HashMap<>();
                    map.put("execId", t.getExecId());
                    map.put("symbol", t.getSymbol());
                    map.put("price", t.getPrice());
                    map.put("quantity", t.getQuantity());
                    map.put("buyerClOrdId", t.getBuyOrder().getClOrdId());
                    map.put("sellerClOrdId", t.getSellOrder().getClOrdId());
                    map.put("timestamp", t.getExecTime().toEpochMilli());
                    tradeList.add(map);
                }
                byte[] json = objectMapper.writeValueAsBytes(tradeList);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                exchange.sendResponseHeaders(200, json.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(json);
                }
            } catch (Exception e) {
                logger.error("Error serving trades API", e);
            }
        }
    }

    private class SubmitOrderHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) {
            try {
                if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                    InputStream is = exchange.getRequestBody();
                    Map<String, Object> req = objectMapper.readValue(is, Map.class);

                    String symbol = (String) req.getOrDefault("symbol", "AAPL");
                    String sideStr = (String) req.getOrDefault("side", "BUY");
                    String typeStr = (String) req.getOrDefault("ordType", "LIMIT");
                    double qty = Double.parseDouble(req.getOrDefault("quantity", "10").toString());
                    double price = Double.parseDouble(req.getOrDefault("price", "100.0").toString());

                    OrderSide side = OrderSide.valueOf(sideStr.toUpperCase());
                    OrderType ordType = OrderType.valueOf(typeStr.toUpperCase());
                    String clOrdId = "WEB-" + System.currentTimeMillis();

                    Order order = new Order(clOrdId, symbol, side, ordType, price, qty, "WEB_CLIENT", "WEB", "ENGINE");
                    matchingEngine.submitOrder(order);

                    Map<String, Object> resp = new HashMap<>();
                    resp.put("success", true);
                    resp.put("orderId", order.getOrderId());
                    resp.put("clOrdId", clOrdId);
                    resp.put("status", order.getStatus().name());

                    byte[] json = objectMapper.writeValueAsBytes(resp);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                    exchange.sendResponseHeaders(200, json.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(json);
                    }
                } else if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                    exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                    exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "POST, OPTIONS");
                    exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
                    exchange.sendResponseHeaders(204, -1);
                }
            } catch (Exception e) {
                logger.error("Error processing web order submission", e);
            }
        }
    }

    private class AgentSessionsHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) {
            try {
                var snapshot = agent.getSessionHealthSnapshot();
                byte[] json = objectMapper.writeValueAsBytes(snapshot);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                exchange.sendResponseHeaders(200, json.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(json);
                }
            } catch (Exception e) {
                logger.error("Error in agent sessions handler", e);
            }
        }
    }

    private class AgentModeHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) {
            try {
                if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                    InputStream is = exchange.getRequestBody();
                    Map<String, Object> req = objectMapper.readValue(is, Map.class);
                    String modeStr = (String) req.get("mode");
                    if (modeStr != null) {
                        agent.setMode(FixSessionAgent.AgentMode.valueOf(modeStr.toUpperCase()));
                    }

                    Map<String, Object> resp = new HashMap<>();
                    resp.put("success", true);
                    resp.put("currentMode", agent.getMode().name());

                    byte[] json = objectMapper.writeValueAsBytes(resp);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                    exchange.sendResponseHeaders(200, json.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(json);
                    }
                }
            } catch (Exception e) {
                logger.error("Error setting agent mode", e);
            }
        }
    }

    private class AgentApproveFixHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) {
            try {
                if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                    InputStream is = exchange.getRequestBody();
                    Map<String, Object> req = objectMapper.readValue(is, Map.class);
                    String incidentId = (String) req.get("incidentId");

                    boolean success = agent.approveAndExecuteFix(incidentId);

                    Map<String, Object> resp = new HashMap<>();
                    resp.put("success", success);
                    resp.put("incidentId", incidentId);

                    byte[] json = objectMapper.writeValueAsBytes(resp);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                    exchange.sendResponseHeaders(200, json.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(json);
                    }
                }
            } catch (Exception e) {
                logger.error("Error approving agent fix", e);
            }
        }
    }

    private class AgentSimulateMismatchHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) {
            try {
                if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                    InputStream is = exchange.getRequestBody();
                    Map<String, Object> req = is.available() > 0 ? objectMapper.readValue(is, Map.class) : new HashMap<>();
                    String sessionId = (String) req.get("sessionId");

                    boolean success = agent.simulateSequenceMismatch(sessionId);

                    Map<String, Object> resp = new HashMap<>();
                    resp.put("success", success);
                    resp.put("message", success ? "Synthetic sequence mismatch injected." : "No active session available for simulation.");

                    byte[] json = objectMapper.writeValueAsBytes(resp);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                    exchange.sendResponseHeaders(200, json.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(json);
                    }
                }
            } catch (Exception e) {
                logger.error("Error simulating sequence mismatch", e);
            }
        }
    }

    private class AgentSimulateNetworkDropHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) {
            try {
                if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                    InputStream is = exchange.getRequestBody();
                    Map<String, Object> req = is.available() > 0 ? objectMapper.readValue(is, Map.class) : new HashMap<>();
                    String sessionId = (String) req.get("sessionId");

                    boolean success = agent.simulateNetworkDrop(sessionId);

                    Map<String, Object> resp = new HashMap<>();
                    resp.put("success", success);
                    resp.put("message", success ? "Synthetic network drop injected." : "No active session available for simulation.");

                    byte[] json = objectMapper.writeValueAsBytes(resp);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                    exchange.sendResponseHeaders(200, json.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(json);
                    }
                }
            } catch (Exception e) {
                logger.error("Error simulating network drop", e);
            }
        }
    }
}
