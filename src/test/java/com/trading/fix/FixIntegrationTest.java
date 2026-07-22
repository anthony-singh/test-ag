package com.trading.fix;

import com.trading.client.FixClientApp;
import com.trading.engine.MatchingEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import quickfix.*;
import quickfix.field.OrdType;
import quickfix.field.Side;

import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.*;

public class FixIntegrationTest {

    private MatchingEngine matchingEngine;
    private FixAcceptorApp acceptorApp;
    private Acceptor acceptor;
    private Initiator initiator;
    private FixClientApp clientApp;

    @BeforeEach
    public void setUp() throws Exception {
        matchingEngine = new MatchingEngine();
        acceptorApp = new FixAcceptorApp(matchingEngine);

        // Start Acceptor on port 9877 for test
        InputStream acceptorConfig = getClass().getClassLoader().getResourceAsStream("acceptor.cfg");
        SessionSettings acceptorSettings = new SessionSettings(acceptorConfig);
        acceptorSettings.setString("SocketAcceptPort", "9877"); // Use test port

        acceptor = new SocketAcceptor(
                acceptorApp,
                new MemoryStoreFactory(),
                acceptorSettings,
                new ScreenLogFactory(false, false, false, false),
                new DefaultMessageFactory()
        );
        acceptor.start();

        // Start Initiator connecting to port 9877
        InputStream initiatorConfig = getClass().getClassLoader().getResourceAsStream("initiator.cfg");
        SessionSettings initiatorSettings = new SessionSettings(initiatorConfig);
        initiatorSettings.setString("SocketConnectPort", "9877"); // Use test port

        clientApp = new FixClientApp();
        initiator = new SocketInitiator(
                clientApp,
                new MemoryStoreFactory(),
                initiatorSettings,
                new ScreenLogFactory(false, false, false, false),
                new DefaultMessageFactory()
        );
        initiator.start();

        // Wait for connection logon
        int retries = 0;
        while (!clientApp.isConnected() && retries < 20) {
            Thread.sleep(250);
            retries++;
        }
        assertTrue(clientApp.isConnected(), "FIX Client should log on to FIX Acceptor server");
    }

    @AfterEach
    public void tearDown() {
        if (initiator != null) initiator.stop();
        if (acceptor != null) acceptor.stop();
    }

    @Test
    public void testNewOrderSingleOverFixProtocol() throws InterruptedException {
        // Send Buy Limit Order via FIX Protocol
        clientApp.sendNewOrderSingle("AAPL", Side.BUY, OrdType.LIMIT, 100, 155.00, "FIX-TEST-B1");

        // Send Sell Limit Order via FIX Protocol to trigger matching
        clientApp.sendNewOrderSingle("AAPL", Side.SELL, OrdType.LIMIT, 100, 155.00, "FIX-TEST-S1");

        Thread.sleep(500);

        assertEquals(1, matchingEngine.getRecentTrades().size(), "Trade should be matched over FIX protocol");
        var trade = matchingEngine.getRecentTrades().get(0);
        assertEquals("AAPL", trade.getSymbol());
        assertEquals(155.00, trade.getPrice());
        assertEquals(100.0, trade.getQuantity());
        assertEquals("FIX-TEST-B1", trade.getBuyOrder().getClOrdId());
        assertEquals("FIX-TEST-S1", trade.getSellOrder().getClOrdId());
    }
}
