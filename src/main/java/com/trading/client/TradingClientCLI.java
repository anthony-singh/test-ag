package com.trading.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import quickfix.*;
import quickfix.field.OrdType;
import quickfix.field.Side;

import java.io.InputStream;
import java.util.Scanner;

public class TradingClientCLI {
    private static final Logger logger = LoggerFactory.getLogger(TradingClientCLI.class);

    public static void main(String[] args) {
        try {
            String configFile = "initiator.cfg";
            InputStream configStream = TradingClientCLI.class.getClassLoader().getResourceAsStream(configFile);
            if (configStream == null) {
                logger.error("Configuration file not found: {}", configFile);
                return;
            }

            SessionSettings settings = new SessionSettings(configStream);
            FixClientApp clientApp = new FixClientApp();
            MessageStoreFactory storeFactory = new FileStoreFactory(settings);
            LogFactory logFactory = new CompositeLogFactory(new LogFactory[] {
                    new ScreenLogFactory(settings),
                    new FileLogFactory(settings)
            });
            MessageFactory messageFactory = new DefaultMessageFactory();

            Initiator initiator = new SocketInitiator(clientApp, storeFactory, settings, logFactory, messageFactory);
            initiator.start();

            logger.info("Connecting FIX Client to Trading Engine (Port 9876)...");

            // Wait for logon connection
            int waitSeconds = 0;
            while (!clientApp.isConnected() && waitSeconds < 10) {
                Thread.sleep(500);
                waitSeconds++;
            }

            if (!clientApp.isConnected()) {
                logger.warn("Could not log on to FIX acceptor within 5 seconds. Make sure TradingEngineServer is running!");
            } else {
                logger.info(">>> SUCCESS: FIX Client connected and logged on! <<<");
            }

            printHelp();

            Scanner scanner = new Scanner(System.in);
            long orderCounter = 1;

            while (true) {
                System.out.print("\nFIX-CLIENT> ");
                if (!scanner.hasNextLine()) break;
                String line = scanner.nextLine().trim();
                if (line.equalsIgnoreCase("exit") || line.equalsIgnoreCase("quit")) {
                    break;
                }

                if (line.isEmpty()) continue;

                String[] parts = line.split("\\s+");
                String cmd = parts[0].toLowerCase();

                try {
                    switch (cmd) {
                        case "help":
                            printHelp();
                            break;
                        case "buy":
                        case "sell":
                            if (parts.length < 4) {
                                System.out.println("Usage: buy|sell <symbol> <qty> <price>");
                                break;
                            }
                            String sym = parts[1];
                            double qty = Double.parseDouble(parts[2]);
                            double px = Double.parseDouble(parts[3]);
                            char sideChar = cmd.equals("buy") ? Side.BUY : Side.SELL;
                            String clOrdId = "CLI-" + (orderCounter++);
                            clientApp.sendNewOrderSingle(sym, sideChar, OrdType.LIMIT, qty, px, clOrdId);
                            break;

                        case "m-buy":
                        case "m-sell":
                            if (parts.length < 3) {
                                System.out.println("Usage: m-buy|m-sell <symbol> <qty>");
                                break;
                            }
                            String mSym = parts[1];
                            double mQty = Double.parseDouble(parts[2]);
                            char mSideChar = cmd.equals("m-buy") ? Side.BUY : Side.SELL;
                            String mClOrdId = "CLI-M-" + (orderCounter++);
                            clientApp.sendNewOrderSingle(mSym, mSideChar, OrdType.MARKET, mQty, 0.0, mClOrdId);
                            break;

                        case "cancel":
                            if (parts.length < 3) {
                                System.out.println("Usage: cancel <symbol> <origClOrdId>");
                                break;
                            }
                            String cSym = parts[1];
                            String origClOrdId = parts[2];
                            String cancelClOrdId = "CLI-CXL-" + (orderCounter++);
                            clientApp.sendOrderCancelRequest(origClOrdId, cSym, cancelClOrdId);
                            break;

                        case "benchmark":
                            int count = parts.length > 1 ? Integer.parseInt(parts[1]) : 20;
                            System.out.println("Submitting " + count + " buy & sell limit orders for AAPL...");
                            for (int i = 0; i < count; i++) {
                                String bClOrdId = "BENCH-B-" + (orderCounter++);
                                String sClOrdId = "BENCH-S-" + (orderCounter++);
                                double bPx = 145.0 + (i % 10);
                                double sPx = 146.0 + (i % 10);
                                clientApp.sendNewOrderSingle("AAPL", Side.BUY, OrdType.LIMIT, 100, bPx, bClOrdId);
                                clientApp.sendNewOrderSingle("AAPL", Side.SELL, OrdType.LIMIT, 100, sPx, sClOrdId);
                                Thread.sleep(50);
                            }
                            break;

                        default:
                            System.out.println("Unknown command: " + cmd + ". Type 'help' for instructions.");
                    }
                } catch (Exception e) {
                    System.out.println("Error executing command: " + e.getMessage());
                }
            }

            logger.info("Stopping FIX Client...");
            initiator.stop();
            System.exit(0);

        } catch (Exception e) {
            logger.error("FIX Client CLI Error", e);
        }
    }

    private static void printHelp() {
        System.out.println("==================================================================");
        System.out.println("                     FIX CLIENT COMMANDS                          ");
        System.out.println("==================================================================");
        System.out.println("  buy <symbol> <qty> <price>      : Submit Limit Buy Order");
        System.out.println("  sell <symbol> <qty> <price>     : Submit Limit Sell Order");
        System.out.println("  m-buy <symbol> <qty>            : Submit Market Buy Order");
        System.out.println("  m-sell <symbol> <qty>           : Submit Market Sell Order");
        System.out.println("  cancel <symbol> <origClOrdId>   : Cancel an active order");
        System.out.println("  benchmark <count>               : Run order matching load test");
        System.out.println("  help                            : Print this help menu");
        System.out.println("  exit / quit                     : Exit client CLI");
        System.out.println("==================================================================");
    }
}
