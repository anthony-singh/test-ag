package com.trading.model;

public enum OrderSide {
    BUY('1'),
    SELL('2');

    private final char fixValue;

    OrderSide(char fixValue) {
        this.fixValue = fixValue;
    }

    public char getFixValue() {
        return fixValue;
    }

    public static OrderSide fromFixValue(char fixValue) {
        if (fixValue == '1') return BUY;
        if (fixValue == '2') return SELL;
        throw new IllegalArgumentException("Unknown FIX side: " + fixValue);
    }
}
