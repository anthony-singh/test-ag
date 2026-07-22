package com.trading.engine;

import com.trading.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;

public class OrderBook {
    private static final Logger logger = LoggerFactory.getLogger(OrderBook.class);

    private final String symbol;
    private final ReentrantLock lock = new ReentrantLock();

    // Bids sorted descending by price (highest bid first)
    private final NavigableMap<Double, LinkedList<Order>> bids = new TreeMap<>(Collections.reverseOrder());
    // Asks sorted ascending by price (lowest ask first)
    private final NavigableMap<Double, LinkedList<Order>> asks = new TreeMap<>();

    // Quick lookup table for orders by ClOrdID
    private final Map<String, Order> orderMap = new ConcurrentHashMap<>();

    private final List<TradeExecutionListener> listeners = new CopyOnWriteArrayList();

    public interface TradeExecutionListener {
        void onTradeExecuted(TradeExecution trade);
        void onOrderStatusChanged(Order order);
    }

    public OrderBook(String symbol) {
        this.symbol = symbol.toUpperCase();
    }

    public String getSymbol() {
        return symbol;
    }

    public void addListener(TradeExecutionListener listener) {
        listeners.add(listener);
    }

    public void removeListener(TradeExecutionListener listener) {
        listeners.remove(listener);
    }

    public List<TradeExecution> processOrder(Order order) {
        lock.lock();
        try {
            orderMap.put(order.getClOrdId(), order);
            order.setStatus(OrderStatus.NEW);
            notifyOrderStatusChanged(order);

            List<TradeExecution> executions = new ArrayList<>();

            if (order.getSide() == OrderSide.BUY) {
                matchBuyOrder(order, executions);
            } else {
                matchSellOrder(order, executions);
            }

            return executions;
        } finally {
            lock.unlock();
        }
    }

    private void matchBuyOrder(Order buyOrder, List<TradeExecution> executions) {
        Iterator<Map.Entry<Double, LinkedList<Order>>> askIterator = asks.entrySet().iterator();

        while (askIterator.hasNext() && buyOrder.getLeavesQuantity() > 0) {
            Map.Entry<Double, LinkedList<Order>> entry = askIterator.next();
            double bestAskPrice = entry.getKey();

            // For limit order, check if buy price < best ask price
            if (buyOrder.getOrdType() == OrderType.LIMIT && buyOrder.getPrice() < bestAskPrice) {
                break; // No match possible
            }

            LinkedList<Order> askQueue = entry.getValue();
            Iterator<Order> queueIterator = askQueue.iterator();

            while (queueIterator.hasNext() && buyOrder.getLeavesQuantity() > 0) {
                Order sellOrder = queueIterator.next();
                double fillQty = Math.min(buyOrder.getLeavesQuantity(), sellOrder.getLeavesQuantity());
                double executionPrice = sellOrder.getPrice(); // Passive price matching

                // Execute fill on both orders
                buyOrder.executeFill(fillQty, executionPrice);
                sellOrder.executeFill(fillQty, executionPrice);

                TradeExecution trade = new TradeExecution(buyOrder, sellOrder, symbol, executionPrice, fillQty);
                executions.add(trade);

                logger.info("TRADE MATCHED: {}", trade);
                notifyTradeExecuted(trade);
                notifyOrderStatusChanged(sellOrder);
                notifyOrderStatusChanged(buyOrder);

                if (sellOrder.getLeavesQuantity() == 0) {
                    queueIterator.remove();
                    orderMap.remove(sellOrder.getClOrdId());
                }
            }

            if (askQueue.isEmpty()) {
                askIterator.remove();
            }
        }

        // If buy limit order still has remaining quantity, rest in Bids book
        if (buyOrder.getLeavesQuantity() > 0) {
            if (buyOrder.getOrdType() == OrderType.LIMIT) {
                bids.computeIfAbsent(buyOrder.getPrice(), p -> new LinkedList<>()).add(buyOrder);
                logger.info("Resting BUY Limit Order added to Bids: {}", buyOrder);
            } else {
                // Market order unfilled portion is canceled
                buyOrder.setStatus(buyOrder.getCumQuantity() > 0 ? OrderStatus.PARTIALLY_FILLED : OrderStatus.CANCELED);
                notifyOrderStatusChanged(buyOrder);
                orderMap.remove(buyOrder.getClOrdId());
            }
        }
    }

    private void matchSellOrder(Order sellOrder, List<TradeExecution> executions) {
        Iterator<Map.Entry<Double, LinkedList<Order>>> bidIterator = bids.entrySet().iterator();

        while (bidIterator.hasNext() && sellOrder.getLeavesQuantity() > 0) {
            Map.Entry<Double, LinkedList<Order>> entry = bidIterator.next();
            double bestBidPrice = entry.getKey();

            // For limit order, check if sell price > best bid price
            if (sellOrder.getOrdType() == OrderType.LIMIT && sellOrder.getPrice() > bestBidPrice) {
                break; // No match possible
            }

            LinkedList<Order> bidQueue = entry.getValue();
            Iterator<Order> queueIterator = bidQueue.iterator();

            while (queueIterator.hasNext() && sellOrder.getLeavesQuantity() > 0) {
                Order buyOrder = queueIterator.next();
                double fillQty = Math.min(sellOrder.getLeavesQuantity(), buyOrder.getLeavesQuantity());
                double executionPrice = buyOrder.getPrice(); // Passive price matching

                // Execute fill on both orders
                sellOrder.executeFill(fillQty, executionPrice);
                buyOrder.executeFill(fillQty, executionPrice);

                TradeExecution trade = new TradeExecution(buyOrder, sellOrder, symbol, executionPrice, fillQty);
                executions.add(trade);

                logger.info("TRADE MATCHED: {}", trade);
                notifyTradeExecuted(trade);
                notifyOrderStatusChanged(buyOrder);
                notifyOrderStatusChanged(sellOrder);

                if (buyOrder.getLeavesQuantity() == 0) {
                    queueIterator.remove();
                    orderMap.remove(buyOrder.getClOrdId());
                }
            }

            if (bidQueue.isEmpty()) {
                bidIterator.remove();
            }
        }

        // If sell limit order still has remaining quantity, rest in Asks book
        if (sellOrder.getLeavesQuantity() > 0) {
            if (sellOrder.getOrdType() == OrderType.LIMIT) {
                asks.computeIfAbsent(sellOrder.getPrice(), p -> new LinkedList<>()).add(sellOrder);
                logger.info("Resting SELL Limit Order added to Asks: {}", sellOrder);
            } else {
                // Market order unfilled portion is canceled
                sellOrder.setStatus(sellOrder.getCumQuantity() > 0 ? OrderStatus.PARTIALLY_FILLED : OrderStatus.CANCELED);
                notifyOrderStatusChanged(sellOrder);
                orderMap.remove(sellOrder.getClOrdId());
            }
        }
    }

    public boolean cancelOrder(String clOrdId) {
        lock.lock();
        try {
            Order order = orderMap.get(clOrdId);
            if (order == null) return false;

            NavigableMap<Double, LinkedList<Order>> book = (order.getSide() == OrderSide.BUY) ? bids : asks;
            LinkedList<Order> queue = book.get(order.getPrice());
            if (queue != null) {
                boolean removed = queue.removeIf(o -> o.getClOrdId().equals(clOrdId));
                if (queue.isEmpty()) {
                    book.remove(order.getPrice());
                }
                if (removed) {
                    order.setStatus(OrderStatus.CANCELED);
                    notifyOrderStatusChanged(order);
                    orderMap.remove(clOrdId);
                    logger.info("Order canceled successfully: {}", clOrdId);
                    return true;
                }
            }
            return false;
        } finally {
            lock.unlock();
        }
    }

    public Order getOrder(String clOrdId) {
        return orderMap.get(clOrdId);
    }

    public Map<String, Object> getDepthSnapshot() {
        lock.lock();
        try {
            List<Map<String, Object>> bidList = new ArrayList<>();
            for (Map.Entry<Double, LinkedList<Order>> entry : bids.entrySet()) {
                double totalQty = entry.getValue().stream().mapToDouble(Order::getLeavesQuantity).sum();
                Map<String, Object> level = new HashMap<>();
                level.put("price", entry.getKey());
                level.put("quantity", totalQty);
                level.put("orders", entry.getValue().size());
                bidList.add(level);
            }

            List<Map<String, Object>> askList = new ArrayList<>();
            for (Map.Entry<Double, LinkedList<Order>> entry : asks.entrySet()) {
                double totalQty = entry.getValue().stream().mapToDouble(Order::getLeavesQuantity).sum();
                Map<String, Object> level = new HashMap<>();
                level.put("price", entry.getKey());
                level.put("quantity", totalQty);
                level.put("orders", entry.getValue().size());
                askList.add(level);
            }

            Map<String, Object> snapshot = new HashMap<>();
            snapshot.put("symbol", symbol);
            snapshot.put("bids", bidList);
            snapshot.put("asks", askList);
            snapshot.put("timestamp", System.currentTimeMillis());
            return snapshot;
        } finally {
            lock.unlock();
        }
    }

    private void notifyTradeExecuted(TradeExecution trade) {
        for (TradeExecutionListener listener : listeners) {
            try {
                listener.onTradeExecuted(trade);
            } catch (Exception e) {
                logger.error("Error notifying trade execution listener", e);
            }
        }
    }

    private void notifyOrderStatusChanged(Order order) {
        for (TradeExecutionListener listener : listeners) {
            try {
                listener.onOrderStatusChanged(order);
            } catch (Exception e) {
                logger.error("Error notifying order status listener", e);
            }
        }
    }
}
