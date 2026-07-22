package com.trading.engine;

import com.trading.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class OrderBookTest {

    private OrderBook orderBook;

    @BeforeEach
    public void setUp() {
        orderBook = new OrderBook("AAPL");
    }

    @Test
    public void testSingleOrderInsertion() {
        Order buyOrder = new Order("CL-1", "AAPL", OrderSide.BUY, OrderType.LIMIT, 150.00, 100, "ACC1", "CLIENT", "ENGINE");
        List<TradeExecution> trades = orderBook.processOrder(buyOrder);

        assertTrue(trades.isEmpty(), "No trades should occur on single order insertion");
        assertEquals(OrderStatus.NEW, buyOrder.getStatus());
        assertEquals(100.0, buyOrder.getLeavesQuantity());
        assertEquals(0.0, buyOrder.getCumQuantity());

        var depth = orderBook.getDepthSnapshot();
        List<?> bids = (List<?>) depth.get("bids");
        assertEquals(1, bids.size());
    }

    @Test
    public void testExactMatchExecution() {
        Order buyOrder = new Order("CL-BUY-1", "AAPL", OrderSide.BUY, OrderType.LIMIT, 150.00, 100, "ACC1", "CLIENT", "ENGINE");
        orderBook.processOrder(buyOrder);

        Order sellOrder = new Order("CL-SELL-1", "AAPL", OrderSide.SELL, OrderType.LIMIT, 150.00, 100, "ACC2", "CLIENT", "ENGINE");
        List<TradeExecution> trades = orderBook.processOrder(sellOrder);

        assertEquals(1, trades.size());
        TradeExecution trade = trades.get(0);
        assertEquals(150.00, trade.getPrice());
        assertEquals(100.0, trade.getQuantity());

        assertEquals(OrderStatus.FILLED, buyOrder.getStatus());
        assertEquals(OrderStatus.FILLED, sellOrder.getStatus());
        assertEquals(0.0, buyOrder.getLeavesQuantity());
        assertEquals(0.0, sellOrder.getLeavesQuantity());
    }

    @Test
    public void testPartialFillExecution() {
        Order buyOrder = new Order("CL-BUY-1", "AAPL", OrderSide.BUY, OrderType.LIMIT, 150.00, 100, "ACC1", "CLIENT", "ENGINE");
        orderBook.processOrder(buyOrder);

        Order sellOrder = new Order("CL-SELL-1", "AAPL", OrderSide.SELL, OrderType.LIMIT, 150.00, 40, "ACC2", "CLIENT", "ENGINE");
        List<TradeExecution> trades = orderBook.processOrder(sellOrder);

        assertEquals(1, trades.size());
        TradeExecution trade = trades.get(0);
        assertEquals(40.0, trade.getQuantity());

        assertEquals(OrderStatus.PARTIALLY_FILLED, buyOrder.getStatus());
        assertEquals(OrderStatus.FILLED, sellOrder.getStatus());
        assertEquals(60.0, buyOrder.getLeavesQuantity());
        assertEquals(0.0, sellOrder.getLeavesQuantity());
    }

    @Test
    public void testPriceTimePriority() {
        Order buy1 = new Order("CL-B1", "AAPL", OrderSide.BUY, OrderType.LIMIT, 150.00, 50, "ACC1", "CLIENT", "ENGINE");
        Order buy2 = new Order("CL-B2", "AAPL", OrderSide.BUY, OrderType.LIMIT, 152.00, 50, "ACC2", "CLIENT", "ENGINE");
        orderBook.processOrder(buy1);
        orderBook.processOrder(buy2);

        // Aggressive sell order should match against buy2 (higher price = $152.00) first
        Order sell = new Order("CL-S1", "AAPL", OrderSide.SELL, OrderType.LIMIT, 149.00, 50, "ACC3", "CLIENT", "ENGINE");
        List<TradeExecution> trades = orderBook.processOrder(sell);

        assertEquals(1, trades.size());
        assertEquals(152.00, trades.get(0).getPrice());
        assertEquals(OrderStatus.FILLED, buy2.getStatus());
        assertEquals(OrderStatus.NEW, buy1.getStatus());
    }

    @Test
    public void testMarketOrderExecution() {
        Order sellLimit = new Order("CL-S1", "AAPL", OrderSide.SELL, OrderType.LIMIT, 150.00, 100, "ACC1", "CLIENT", "ENGINE");
        orderBook.processOrder(sellLimit);

        Order buyMarket = new Order("CL-BM1", "AAPL", OrderSide.BUY, OrderType.MARKET, 0.0, 50, "ACC2", "CLIENT", "ENGINE");
        List<TradeExecution> trades = orderBook.processOrder(buyMarket);

        assertEquals(1, trades.size());
        assertEquals(150.00, trades.get(0).getPrice());
        assertEquals(50.0, trades.get(0).getQuantity());
        assertEquals(OrderStatus.FILLED, buyMarket.getStatus());
    }

    @Test
    public void testOrderCancellation() {
        Order buyOrder = new Order("CL-BUY-CXL", "AAPL", OrderSide.BUY, OrderType.LIMIT, 150.00, 100, "ACC1", "CLIENT", "ENGINE");
        orderBook.processOrder(buyOrder);

        boolean canceled = orderBook.cancelOrder("CL-BUY-CXL");
        assertTrue(canceled, "Order cancellation should succeed");
        assertEquals(OrderStatus.CANCELED, buyOrder.getStatus());

        var depth = orderBook.getDepthSnapshot();
        List<?> bids = (List<?>) depth.get("bids");
        assertTrue(bids.isEmpty(), "Order book should be empty after cancellation");
    }
}
