package com.travelplanner.api.validation;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;

/**
 * Converts a JSON value to a date the way pydantic-core 2 does for a {@code date} field in lax mode (the rules
 * come from the Rust crate {@code speedate}). The error types, messages and context are the ones of pydantic.
 *
 * <p>Known limits: error messages for malformed times and time zones after the date follow speedate's wording
 * from memory and are only covered for the cases in the Python fixture.
 */
final class PyDates {

    /** The value is not a valid date. */
    static final class DateFailure extends RuntimeException {
        final String type;
        final String msg;
        final transient Map<String, Object> ctx;

        DateFailure(String type, String msg, Map<String, Object> ctx) {
            super(msg, null, false, false);
            this.type = type;
            this.msg = msg;
            this.ctx = ctx;
        }
    }

    private PyDates() {
    }

    static LocalDate parse(JsonNode value) {
        if (value.isTextual()) {
            return fromString(value.asText());
        }
        if (value.isIntegralNumber()) {
            return fromTimestamp(new BigDecimal(value.bigIntegerValue()));
        }
        if (value.isFloatingPointNumber()) {
            return fromTimestamp(value.decimalValue());
        }
        throw new DateFailure("date_type", "Input should be a valid date", null);
    }

    private static DateFailure inexact() {
        return new DateFailure("date_from_datetime_inexact",
                "Datetimes provided to dates should have zero time - e.g. be exact dates", null);
    }

    private static DateFailure parsing(String error) {
        return new DateFailure("date_from_datetime_parsing", "Input should be a valid date or datetime, " + error,
                Map.of("error", error));
    }

    private static LocalDate fromString(String text) {
        try {
            return fromDateTimeString(text);
        } catch (DateFailure failure) {
            // pydantic then tries the text as a number of seconds (or milliseconds) since 1970
            BigDecimal number = numeric(text);
            if (number == null) {
                throw failure;
            }
            return fromTimestamp(number);
        }
    }

    /** Python {@code float(text)} for the plain forms: digits, optional sign, point and exponent. */
    private static BigDecimal numeric(String text) {
        if (!text.matches("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?")) {
            return null;
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDate fromTimestamp(BigDecimal number) {
        // speedate: values beyond 2e10 are milliseconds
        BigDecimal seconds = number.abs().compareTo(new BigDecimal("20000000000")) > 0
                ? number.divide(BigDecimal.valueOf(1000)) : number;
        BigInteger whole = seconds.setScale(0, RoundingMode.FLOOR).toBigInteger();
        boolean fraction = seconds.compareTo(new BigDecimal(whole)) != 0;
        if (fraction || whole.mod(BigInteger.valueOf(86400)).signum() != 0) {
            throw inexact();
        }
        BigInteger days = whole.divide(BigInteger.valueOf(86400));
        if (days.abs().compareTo(BigInteger.valueOf(100_000_000L)) > 0) {
            throw parsing("date is outside the supported range");
        }
        return LocalDate.ofEpochDay(days.longValue());
    }

    // ---------------------------------------------------------------- strings

    private static LocalDate fromDateTimeString(String text) {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        if (b.length < 10) {
            throw parsing("input is too short");
        }
        int year = digits(b, 0, 4, "year");
        if (b[4] != '-') {
            throw parsing("invalid date separator, expected `-`");
        }
        int month = digits(b, 5, 2, "month");
        if (b[7] != '-') {
            throw parsing("invalid date separator, expected `-`");
        }
        int day = digits(b, 8, 2, "day");
        if (month < 1 || month > 12) {
            throw parsing("month value is outside expected range of 1-12");
        }
        // year 0 is a leap year, like year 2000
        int max = YearMonth.of(year == 0 ? 2000 : year, month).lengthOfMonth();
        if (day < 1 || day > max) {
            throw parsing("day value is outside expected range");
        }
        if (b.length > 10) {
            requireMidnight(b, 10);
        }
        if (year == 0) {
            throw new DateFailure("date_parsing",
                    "Input should be a valid date in the format YYYY-MM-DD, year 0 is out of range",
                    Map.of("error", "year 0 is out of range"));
        }
        return LocalDate.of(year, month, day);
    }

    private static int digits(byte[] b, int from, int count, String what) {
        int value = 0;
        for (int i = from; i < from + count; i++) {
            if (b[i] < '0' || b[i] > '9') {
                throw parsing("invalid character in " + what);
            }
            value = value * 10 + (b[i] - '0');
        }
        return value;
    }

    /** Parses the time that follows the date and throws unless it is 00:00:00 (any time zone). */
    private static void requireMidnight(byte[] b, int at) {
        byte separator = b[at];
        if (separator != 'T' && separator != 't' && separator != ' ' && separator != '_') {
            throw parsing("invalid datetime separator, expected `T`, `t`, `_` or space");
        }
        int i = at + 1;
        if (b.length - i < 5) {
            throw parsing("input is too short");
        }
        int hour = digits(b, i, 2, "hour");
        if (b[i + 2] != ':') {
            throw parsing("invalid time separator, expected `:`");
        }
        int minute = digits(b, i + 3, 2, "minute");
        i += 5;
        int second = 0;
        boolean fractionIsZero = true;
        if (i < b.length && b[i] == ':') {
            if (b.length - i < 3) {
                throw parsing("input is too short");
            }
            second = digits(b, i + 1, 2, "second");
            i += 3;
            if (i < b.length && (b[i] == '.' || b[i] == ',')) {
                i++;
                int start = i;
                while (i < b.length && b[i] >= '0' && b[i] <= '9') {
                    fractionIsZero &= b[i] == '0';
                    i++;
                }
                if (i == start) {
                    throw parsing("second fraction digits missing after `.`");
                }
                if (i - start > 9) {
                    throw parsing("second fraction value is more than 9 digits long");
                }
            }
        }
        if (hour > 23) {
            throw parsing("hour value is outside expected range of 0-23");
        }
        if (minute > 59) {
            throw parsing("minute value is outside expected range of 0-59");
        }
        if (second > 59) {
            throw parsing("second value is outside expected range of 0-59");
        }
        if (i < b.length) {
            checkZone(b, i);
        }
        if (hour != 0 || minute != 0 || second != 0 || !fractionIsZero) {
            throw inexact();
        }
    }

    private static void checkZone(byte[] b, int i) {
        byte sign = b[i];
        if (sign == 'Z' || sign == 'z') {
            if (i + 1 != b.length) {
                throw parsing("extra characters found after parsing");
            }
            return;
        }
        if (sign != '+' && sign != '-') {
            throw parsing("invalid timezone sign");
        }
        if (b.length - i - 1 < 2) {
            throw parsing("invalid timezone hour");
        }
        int hour = digits(b, i + 1, 2, "timezone hour");
        int j = i + 3;
        if (j < b.length && b[j] == ':') {
            j++;
        }
        int minute = 0;
        if (j < b.length) {
            if (b.length - j < 2) {
                throw parsing("invalid timezone minute");
            }
            minute = digits(b, j, 2, "timezone minute");
            j += 2;
        }
        if (j != b.length) {
            throw parsing("extra characters found after parsing");
        }
        if (hour > 23 || minute > 59) {
            throw parsing("timezone offset is outside expected range");
        }
    }
}
