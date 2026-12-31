package com.netakiryosuke.mockpsp.domain.valueobject;

public enum MockInstrumentCode {
    MOCK_VISA("MOCK VISA", "0001"),
    MOCK_MASTERCARD("MOCK MASTERCARD", "0002"),
    MOCK_DECLINE("MOCK DECLINE", "0003");

    private final String brand;
    private final String lastFour;

    MockInstrumentCode(String brand, String lastFour) {
        this.brand = brand;
        this.lastFour = lastFour;
    }

    public String brand() {
        return brand;
    }

    public String lastFour() {
        return lastFour;
    }
}
