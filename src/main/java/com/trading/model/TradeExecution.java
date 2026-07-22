package com.trading.model;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

public class TradeExecution {
    private static final AtomicLong EXEC_ID_GEN = new AtomicLong(5000);

    private final String execId;
    private final Order buyOrder;
    private final Order sellOrder;
    private final String symbol;
    private final double price;
    private final double quantity;
    private final Instant execTime;

    public TradeExecution(Order buyOrder, Order sellOrder, String symbol, double price, double quantity) {
        this.execId = "EXEC-" + EXEC_ID_GEN.getAndIncrement();
        this.buyOrder = buyOrder;
        this.sellOrder = sellOrder;
        this.symbol = symbol;
        this.price = price;
        this.quantity = quantity;
        this.execTime = Instant.now();
    }

    public String getExecId() {
        return execId;
    }

    public Order getBuyOrder() {
        return buyOrder;
    }

    public Order getSellOrder() {
        return sellOrder;
    }

    public String getSymbol() {
        return symbol;
    }

    public double getPrice() {
        return price;
    }

    public double getQuantity() {
        return quantity;
    }

    public Instant getExecTime() {
        return execTime;
    }

    @Override
    public String toString() {
        return String.format("TradeExecution[ExecID=%s, Symbol=%s, Price=%.2f, Qty=%.2f, BuyerClOrdID=%s, SellerClOrdID=%s]",
                execId, symbol, price, quantity, buyOrder.getClOrdId(), sellOrder.getClOrdId());
    }
}
