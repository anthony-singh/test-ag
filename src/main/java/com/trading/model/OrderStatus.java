package com.trading.model;

public enum OrderStatus {
    PENDING_NEW('A'),
    NEW('0'),
    PARTIALLY_FILLED('1'),
    FILLED('2'),
    CANCELED('4'),
    REJECTED('8');

    private final char fixValue;

    OrderStatus(char fixValue) {
        this.fixValue = fixValue;
    }

    public char getFixValue() {
        return fixValue;
    }
}
