package com.travelplanner.api.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.travelplanner.api.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads the body of a request like FastAPI does for a single pydantic body parameter, including its errors for a
 * missing body, malformed JSON and a body that is not an object.
 */
public final class RequestBodies {

    private static final List<Object> BODY = List.of("body");
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private RequestBodies() {
    }

    /**
     * Returns the body as a JSON object.
     *
     * @throws RequestValidationException with the pydantic error for a missing body, invalid JSON or a non-object
     * @throws ApiException               400 when the body is not valid UTF-8
     */
    public static JsonNode object(HttpServletRequest request) {
        byte[] bytes;
        try {
            bytes = request.getInputStream().readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (bytes.length == 0) {
            throw missing();
        }
        JsonNode body;
        if (isJson(request.getContentType())) {
            body = parseJson(bytes);
            if (body.isNull()) {
                throw missing();
            }
        } else {
            body = NODES.textNode(new String(bytes, StandardCharsets.UTF_8));
        }
        if (!body.isObject()) {
            throw new RequestValidationException(new ValidationError("model_attributes_type", BODY,
                    "Input should be a valid dictionary or object to extract fields from", body, null));
        }
        return body;
    }

    private static RequestValidationException missing() {
        return new RequestValidationException(new ValidationError("missing", BODY, "Field required",
                NODES.nullNode(), null));
    }

    private static JsonNode parseJson(byte[] bytes) {
        int offset = bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF ? 3 : 0;
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset)).toString();
        } catch (CharacterCodingException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "There was an error parsing the body");
        }
        try {
            return PyJsonParser.parse(text);
        } catch (PyJsonException e) {
            throw new RequestValidationException(new ValidationError("json_invalid",
                    List.of("body", e.getPosition()), "JSON decode error", NODES.objectNode(),
                    Map.of("error", e.getMessage())));
        }
    }

    /**
     * FastAPI parses the body as JSON when there is no content type, or when it is {@code application/json} or
     * {@code application/*+json}.
     */
    static boolean isJson(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return true;
        }
        String type = contentType;
        int semicolon = type.indexOf(';');
        if (semicolon >= 0) {
            type = type.substring(0, semicolon);
        }
        type = type.strip().toLowerCase(Locale.ROOT);
        int slash = type.indexOf('/');
        if (slash <= 0 || slash != type.lastIndexOf('/')) {
            return false;
        }
        String main = type.substring(0, slash);
        String sub = type.substring(slash + 1);
        return main.equals("application") && (sub.equals("json") || sub.endsWith("+json"));
    }
}
