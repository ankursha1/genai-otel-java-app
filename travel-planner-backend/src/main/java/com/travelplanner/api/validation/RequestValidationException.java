package com.travelplanner.api.validation;

import java.util.List;

/** The request did not pass validation; answered with 422 and the errors as {@code detail}. */
public class RequestValidationException extends RuntimeException {

    private final transient List<ValidationError> errors;

    public RequestValidationException(List<ValidationError> errors) {
        super("Request validation failed: " + errors.size() + " error(s)", null, false, false);
        this.errors = List.copyOf(errors);
    }

    public RequestValidationException(ValidationError error) {
        this(List.of(error));
    }

    public List<ValidationError> getErrors() {
        return errors;
    }
}
