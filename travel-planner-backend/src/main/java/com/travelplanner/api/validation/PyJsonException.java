package com.travelplanner.api.validation;

/** A JSON syntax error with the message and the position (in code points) that CPython's {@code json} reports. */
public class PyJsonException extends Exception {

    private final int position;

    public PyJsonException(String message, int position) {
        super(message, null, false, false);
        this.position = position;
    }

    public int getPosition() {
        return position;
    }
}
