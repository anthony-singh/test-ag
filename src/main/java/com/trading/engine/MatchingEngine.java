package com.trading.engine;

import com.trading.model.Order;
import com.trading.model.TradeExecution;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class MatchingEngine implements OrderBook.TradeExecutionListener {
    private static final Logger logger = LoggerFactory.getLogger(MatchingEngine.class);

    private final Map<String, OrderBook> books = new ConcurrentHashMap<>();
    private final List<TradeExecution> recentTrades = new CopyOnWriteArrayList<>();
    private final List<OrderBook.TradeExecutionListener> globalListeners = new CopyOnWriteArrayList<>();

    public MatchingEngine() {
        // Pre-create books for popular symbols
        getOrderBook("AAPL");
        getOrderBook("GOOGL");
        getOrderBook("MSFT");
        getOrderBook("BTC/USD");
    }

    public OrderBook getOrderBook(String symbol) {
        String upperSymbol = symbol.toUpperCase();
        return books.computeIfAbsent(upperSymbol, s -> {
            OrderBook book = new OrderBook(s);
            book.addListener(this);
            logger.info("Initialized new OrderBook for symbol: {}", s);
            return book;
        });
    }

    public void addGlobalListener(OrderBook.TradeExecutionListener listener) {
        globalListeners.add(listener);
    }

    public List<TradeExecution> submitOrder(Order order) {
        OrderBook book = getOrderBook(order.getSymbol());
        return book.processOrder(order);
    }

    public boolean cancelOrder(String symbol, String clOrdId) {
        OrderBook book = getOrderBook(symbol);
        return book.cancelOrder(clOrdId);
    }

    public Map<String, Map<String, Object>> getAllDepthSnapshots() {
        Map<String, Map<String, Object>> result = new HashMap<>();
        for (Map.Entry<String, OrderBook> entry : books.entrySet()) {
            result.put(entry.getKey(), entry.getValue().getDepthSnapshot());
        }
        return result;
    }

    public List<TradeExecution> getRecentTrades() {
        return Collections.unmodifiableList(recentTrades);
    }

    @Override
    public void onTradeExecuted(TradeExecution trade) {
        recentTrades.add(0, trade); // Add to head of recent trades
        if (recentTrades.size() > 500) {
            recentTrades.remove(recentTrades.size() - 1);
        }
        for (OrderBook.TradeExecutionListener listener : globalListeners) {
            listener.onTradeExecuted(trade);
        }
    }

    @Override
    public void onOrderStatusChanged(Order order) {
        for (OrderBook.TradeExecutionListener listener : globalListeners) {
            listener.onOrderStatusChanged(order);
        }
    }
}
