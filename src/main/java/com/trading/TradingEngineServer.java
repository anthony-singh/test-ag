package com.trading;

import com.trading.agent.FixSessionAgent;
import com.trading.engine.MatchingEngine;
import com.trading.fix.FixAcceptorApp;
import com.trading.web.DashboardServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import quickfix.*;

import java.io.InputStream;

public class TradingEngineServer {
    private static final Logger logger = LoggerFactory.getLogger(TradingEngineServer.class);

    private final MatchingEngine matchingEngine;
    private final FixSessionAgent agent;
    private final FixAcceptorApp acceptorApp;
    private final Acceptor acceptor;
    private final DashboardServer dashboardServer;

    public TradingEngineServer(String configFile, int httpPort) throws Exception {
        this.matchingEngine = new MatchingEngine();
        this.agent = new FixSessionAgent();
        this.acceptorApp = new FixAcceptorApp(matchingEngine, agent);

        InputStream configStream = getClass().getClassLoader().getResourceAsStream(configFile);
        if (configStream == null) {
            throw new IllegalArgumentException("Configuration file not found in classpath: " + configFile);
        }

        SessionSettings settings = new SessionSettings(configStream);
        MessageStoreFactory storeFactory = new FileStoreFactory(settings);
        LogFactory logFactory = new CompositeLogFactory(new LogFactory[] {
                new ScreenLogFactory(settings),
                new FileLogFactory(settings)
        });
        MessageFactory messageFactory = new DefaultMessageFactory();

        this.acceptor = new SocketAcceptor(acceptorApp, storeFactory, settings, logFactory, messageFactory);
        this.dashboardServer = new DashboardServer(httpPort, matchingEngine, agent);
    }

    public FixSessionAgent getAgent() {
        return agent;
    }

    public void start() throws Exception {
        logger.info("==================================================================");
        logger.info("       STARTING FIX TRADING ENGINE SERVER (JAVA QUICKFIX/J)       ");
        logger.info("==================================================================");

        acceptor.start();
        logger.info("FIX Acceptor socket started successfully.");

        dashboardServer.start();

        logger.info("==================================================================");
        logger.info("FIX Acceptor listening on TCP Port: 9876");
        logger.info("Web Dashboard UI running on:       http://localhost:8080");
        logger.info("Agentic Session Supervisor:        ACTIVE");
        logger.info("==================================================================");
    }

    public void stop() {
        logger.info("Stopping Trading Engine Server...");
        if (agent != null) {
            agent.stop();
        }
        if (acceptor != null) {
            acceptor.stop();
        }
        if (dashboardServer != null) {
            dashboardServer.stop();
        }
        logger.info("Trading Engine Server stopped.");
    }

    public MatchingEngine getMatchingEngine() {
        return matchingEngine;
    }

    public static void main(String[] args) {
        try {
            TradingEngineServer server = new TradingEngineServer("acceptor.cfg", 8080);
            server.start();

            Runtime.getRuntime().addShutdownHook(new Thread(server::stop));

            // Keep main thread alive
            Thread.currentThread().join();
        } catch (Exception e) {
            logger.error("Failed to start Trading Engine Server", e);
            System.exit(1);
        }
    }
}
