package com.trading.model;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

public class Order {
    private static final AtomicLong ID_GENERATOR = new AtomicLong(1000);

    private final String orderId;
    private final String clOrdId;
    private final String symbol;
    private final OrderSide side;
    private final OrderType ordType;
    private final double price;
    private final double initialQuantity;
    private double leavesQuantity;
    private double cumQuantity;
    private double avgPrice;
    private OrderStatus status;
    private final String account;
    private final Instant entryTime;
    private final String sessionSenderCompId;
    private final String sessionTargetCompId;

    public Order(String clOrdId, String symbol, OrderSide side, OrderType ordType,
                 double price, double quantity, String account,
                 String sessionSenderCompId, String sessionTargetCompId) {
        this.orderId = "ORD-" + ID_GENERATOR.getAndIncrement();
        this.clOrdId = clOrdId;
        this.symbol = symbol.toUpperCase();
        this.side = side;
        this.ordType = ordType;
        this.price = price;
        this.initialQuantity = quantity;
        this.leavesQuantity = quantity;
        this.cumQuantity = 0.0;
        this.avgPrice = 0.0;
        this.status = OrderStatus.PENDING_NEW;
        this.account = account != null ? account : "DEFAULT";
        this.entryTime = Instant.now();
        this.sessionSenderCompId = sessionSenderCompId;
        this.sessionTargetCompId = sessionTargetCompId;
    }

    public String getOrderId() {
        return orderId;
    }

    public String getClOrdId() {
        return clOrdId;
    }

    public String getSymbol() {
        return symbol;
    }

    public OrderSide getSide() {
        return side;
    }

    public OrderType getOrdType() {
        return ordType;
    }

    public double getPrice() {
        return price;
    }

    public double getInitialQuantity() {
        return initialQuantity;
    }

    public synchronized double getLeavesQuantity() {
        return leavesQuantity;
    }

    public synchronized double getCumQuantity() {
        return cumQuantity;
    }

    public synchronized double getAvgPrice() {
        return avgPrice;
    }

    public synchronized OrderStatus getStatus() {
        return status;
    }

    public synchronized void setStatus(OrderStatus status) {
        this.status = status;
    }

    public String getAccount() {
        return account;
    }

    public Instant getEntryTime() {
        return entryTime;
    }

    public String getSessionSenderCompId() {
        return sessionSenderCompId;
    }

    public String getSessionTargetCompId() {
        return sessionTargetCompId;
    }

    public synchronized void executeFill(double fillQty, double fillPrice) {
        if (fillQty <= 0) return;
        double currentTotalCost = this.avgPrice * this.cumQuantity;
        double newTotalCost = currentTotalCost + (fillQty * fillPrice);
        this.cumQuantity += fillQty;
        this.leavesQuantity -= fillQty;
        if (this.leavesQuantity < 0.00001) {
            this.leavesQuantity = 0.0;
        }
        this.avgPrice = newTotalCost / this.cumQuantity;

        if (this.leavesQuantity == 0.0) {
            this.status = OrderStatus.FILLED;
        } else {
            this.status = OrderStatus.PARTIALLY_FILLED;
        }
    }

    @Override
    public String toString() {
        return String.format("Order[ID=%s, ClOrdID=%s, %s %s %.2f @ %.2f, Leaves=%.2f, Status=%s]",
                orderId, clOrdId, side, symbol, initialQuantity, price, leavesQuantity, status);
    }
}
