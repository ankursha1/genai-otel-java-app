package com.travelplanner.api;

import org.springframework.http.HttpStatus;

import java.util.Map;

/** Error carrying an HTTP status and a FastAPI style {@code {"detail": ...}} message. */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final Map<String, String> headers;

    public ApiException(HttpStatus status, String detail) {
        this(status, detail, Map.of());
    }

    public ApiException(HttpStatus status, String detail, Map<String, String> headers) {
        super(detail);
        this.status = status;
        this.headers = headers;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getDetail() {
        return getMessage();
    }

    public Map<String, String> getHeaders() {
        return headers;
    }
}
