package com.trading.model;

public enum OrderType {
    MARKET('1'),
    LIMIT('2');

    private final char fixValue;

    OrderType(char fixValue) {
        this.fixValue = fixValue;
    }

    public char getFixValue() {
        return fixValue;
    }

    public static OrderType fromFixValue(char fixValue) {
        if (fixValue == '1') return MARKET;
        if (fixValue == '2') return LIMIT;
        throw new IllegalArgumentException("Unsupported order type: " + fixValue);
    }
}
