package com.travelplanner.api;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Formats date-times like Python's {@code datetime.isoformat()}, which the API clients receive. */
public final class PyDateTime {

    private PyDateTime() {
    }

    /** {@code YYYY-MM-DDTHH:MM:SS}, plus {@code .ffffff} (always six digits) only when the microseconds are not 0. */
    public static String iso(LocalDateTime value) {
        if (value == null) {
            return null;
        }
        StringBuilder text = new StringBuilder(26);
        text.append(String.format("%04d-%02d-%02dT%02d:%02d:%02d", value.getYear(), value.getMonthValue(),
                value.getDayOfMonth(), value.getHour(), value.getMinute(), value.getSecond()));
        int micros = value.getNano() / 1000;
        if (micros != 0) {
            text.append(String.format(".%06d", micros));
        }
        return text.toString();
    }

    /** {@code date.isoformat()}. */
    public static String iso(LocalDate value) {
        return value == null ? null : String.format("%04d-%02d-%02d", value.getYear(), value.getMonthValue(),
                value.getDayOfMonth());
    }
}
