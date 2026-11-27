package com.travelplanner.api.validation;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.BigInteger;

/** Lax integer conversion of pydantic 2 for values that come from JSON (or from a path parameter). */
public final class PyInts {

    /** The value is not an integer. */
    public static final class IntFailure extends Exception {
        final String type;
        final String msg;

        IntFailure(String type, String msg) {
            super(msg, null, false, false);
            this.type = type;
            this.msg = msg;
        }

        public String type() {
            return type;
        }

        public String msg() {
            return msg;
        }
    }

    private PyInts() {
    }

    public static BigInteger parse(JsonNode value) throws IntFailure {
        if (value.isIntegralNumber()) {
            return value.bigIntegerValue();
        }
        if (value.isFloatingPointNumber()) {
            return fromDecimal(value.decimalValue());
        }
        if (value.isBoolean()) {
            return value.asBoolean() ? BigInteger.ONE : BigInteger.ZERO;
        }
        if (value.isTextual()) {
            return fromString(value.asText());
        }
        throw new IntFailure("int_type", "Input should be a valid integer");
    }

    public static BigInteger fromString(String text) throws IntFailure {
        String trimmed = text.strip();
        if (trimmed.matches("[+-]?\\d+")) {
            return new BigInteger(trimmed.startsWith("+") ? trimmed.substring(1) : trimmed);
        }
        if (trimmed.matches("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?")) {
            try {
                // "3.0" is accepted; "3.5" is not (unlike the float 3.5 it is a parsing error, not a fraction error)
                return new BigDecimal(trimmed).toBigIntegerExact();
            } catch (NumberFormatException | ArithmeticException e) {
                // fall through
            }
        }
        throw new IntFailure("int_parsing", "Input should be a valid integer, unable to parse string as an integer");
    }

    private static BigInteger fromDecimal(BigDecimal number) throws IntFailure {
        try {
            return number.toBigIntegerExact();
        } catch (ArithmeticException e) {
            throw new IntFailure("int_from_float",
                    "Input should be a valid integer, got a number with a fractional part");
        }
    }
}
