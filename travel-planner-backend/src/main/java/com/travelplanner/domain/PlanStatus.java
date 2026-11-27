package com.travelplanner.domain;

/**
 * Travel plan status. The database stores the constant NAME (PENDING, ...), exactly like the SQLAlchemy
 * {@code Enum(PlanStatus)} column of the Python backend; the API exposes the lowercase {@link #value()}.
 */
public enum PlanStatus {
    PENDING("pending"),
    PROCESSING("processing"),
    COMPLETED("completed"),
    FAILED("failed");

    private final String value;

    PlanStatus(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }
}
