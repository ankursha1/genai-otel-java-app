package com.travelplanner.api.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigInteger;

/**
 * JSON parser that fails with the same message and position as CPython's {@code json.loads}, because FastAPI
 * returns them in its 422 responses ({@code ctx.error} and the last element of {@code loc}). Positions count code
 * points, like Python string indexes.
 *
 * <p>Differences from CPython: {@code NaN}, {@code Infinity} and {@code -Infinity} are rejected with
 * "Expecting value" (Python accepts them), and there is no recursion limit.
 */
public final class PyJsonParser {

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final int[] s;
    /** Index after the value that the last call of {@link #scanOnce} parsed. */
    private int end;

    private PyJsonParser(String text) {
        this.s = text.codePoints().toArray();
    }

    public static JsonNode parse(String text) throws PyJsonException {
        return new PyJsonParser(text).document();
    }

    private JsonNode document() throws PyJsonException {
        int idx = skipWhitespace(0);
        JsonNode value = scanOnce(idx);
        idx = skipWhitespace(end);
        if (idx != s.length) {
            throw new PyJsonException("Extra data", idx);
        }
        return value;
    }

    private int skipWhitespace(int idx) {
        while (idx < s.length && isWhitespace(s[idx])) {
            idx++;
        }
        return idx;
    }

    private static boolean isWhitespace(int c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    private static boolean isDigit(int c) {
        return c >= '0' && c <= '9';
    }

    private boolean at(int idx, int c) {
        return idx < s.length && s[idx] == c;
    }

    private boolean matches(int idx, String word) {
        if (idx + word.length() > s.length) {
            return false;
        }
        for (int i = 0; i < word.length(); i++) {
            if (s[idx + i] != word.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private JsonNode scanOnce(int idx) throws PyJsonException {
        if (idx >= s.length) {
            throw new PyJsonException("Expecting value", idx);
        }
        int c = s[idx];
        switch (c) {
            case '"':
                return NODES.textNode(scanString(idx + 1));
            case '{':
                return parseObject(idx + 1);
            case '[':
                return parseArray(idx + 1);
            case 'n':
                if (matches(idx, "null")) {
                    end = idx + 4;
                    return NODES.nullNode();
                }
                break;
            case 't':
                if (matches(idx, "true")) {
                    end = idx + 4;
                    return NODES.booleanNode(true);
                }
                break;
            case 'f':
                if (matches(idx, "false")) {
                    end = idx + 5;
                    return NODES.booleanNode(false);
                }
                break;
            default:
                break;
        }
        JsonNode number = parseNumber(idx);
        if (number != null) {
            return number;
        }
        throw new PyJsonException("Expecting value", idx);
    }

    /** {@code -?(0|[1-9]\d*)(\.\d+)?([eE][-+]?\d+)?}; null when there is no number at {@code start}. */
    private JsonNode parseNumber(int start) {
        int i = start;
        if (at(i, '-')) {
            i++;
        }
        if (at(i, '0')) {
            i++;
        } else if (i < s.length && s[i] >= '1' && s[i] <= '9') {
            while (i < s.length && isDigit(s[i])) {
                i++;
            }
        } else {
            return null;
        }
        int integerEnd = i;
        boolean isFloat = false;
        if (at(i, '.') && i + 1 < s.length && isDigit(s[i + 1])) {
            i += 2;
            while (i < s.length && isDigit(s[i])) {
                i++;
            }
            isFloat = true;
        }
        if (at(i, 'e') || at(i, 'E')) {
            int j = i + 1;
            if (at(j, '+') || at(j, '-')) {
                j++;
            }
            if (j < s.length && isDigit(s[j])) {
                while (j < s.length && isDigit(s[j])) {
                    j++;
                }
                i = j;
                isFloat = true;
            }
        }
        end = i;
        String text = new String(s, start, i - start);
        if (isFloat) {
            return NODES.numberNode(Double.parseDouble(text));
        }
        BigInteger value = new BigInteger(new String(s, start, integerEnd - start));
        if (value.bitLength() < 32) {
            return NODES.numberNode(value.intValue());
        }
        if (value.bitLength() < 64) {
            return NODES.numberNode(value.longValue());
        }
        return NODES.numberNode(value);
    }

    private JsonNode parseObject(int idx) throws PyJsonException {
        ObjectNode object = NODES.objectNode();
        idx = skipWhitespace(idx);
        if (at(idx, '}')) {
            end = idx + 1;
            return object;
        }
        while (true) {
            if (!at(idx, '"')) {
                throw new PyJsonException("Expecting property name enclosed in double quotes", idx);
            }
            String key = scanString(idx + 1);
            idx = skipWhitespace(end);
            if (!at(idx, ':')) {
                throw new PyJsonException("Expecting ':' delimiter", idx);
            }
            idx = skipWhitespace(idx + 1);
            JsonNode value = scanOnce(idx);
            object.set(key, value);
            idx = skipWhitespace(end);
            if (at(idx, '}')) {
                end = idx + 1;
                return object;
            }
            if (!at(idx, ',')) {
                throw new PyJsonException("Expecting ',' delimiter", idx);
            }
            idx = skipWhitespace(idx + 1);
        }
    }

    private JsonNode parseArray(int idx) throws PyJsonException {
        ArrayNode array = NODES.arrayNode();
        idx = skipWhitespace(idx);
        if (at(idx, ']')) {
            end = idx + 1;
            return array;
        }
        while (true) {
            array.add(scanOnce(idx));
            idx = skipWhitespace(end);
            if (at(idx, ']')) {
                end = idx + 1;
                return array;
            }
            if (!at(idx, ',')) {
                throw new PyJsonException("Expecting ',' delimiter", idx);
            }
            idx = skipWhitespace(idx + 1);
        }
    }

    /** Port of {@code scanstring_unicode} of CPython's {@code _json.c} (strict mode); {@code from} is after the quote. */
    private String scanString(int from) throws PyJsonException {
        int begin = from - 1;
        StringBuilder out = new StringBuilder();
        int idx = from;
        while (true) {
            int next = idx;
            int c = 0;
            while (next < s.length) {
                c = s[next];
                if (c == '"' || c == '\\') {
                    break;
                }
                if (c <= 0x1f) {
                    throw new PyJsonException("Invalid control character at", next);
                }
                next++;
            }
            if (next >= s.length) {
                throw new PyJsonException("Unterminated string starting at", begin);
            }
            for (int i = idx; i < next; i++) {
                out.appendCodePoint(s[i]);
            }
            next++;
            if (c == '"') {
                end = next;
                return out.toString();
            }
            if (next == s.length) {
                throw new PyJsonException("Unterminated string starting at", begin);
            }
            c = s[next];
            if (c != 'u') {
                idx = next + 1;
                int decoded = switch (c) {
                    case '"', '\\', '/' -> c;
                    case 'b' -> '\b';
                    case 'f' -> '\f';
                    case 'n' -> '\n';
                    case 'r' -> '\r';
                    case 't' -> '\t';
                    default -> 0;
                };
                if (decoded == 0) {
                    throw new PyJsonException("Invalid \\escape", idx - 2);
                }
                out.appendCodePoint(decoded);
            } else {
                next++;
                int stop = next + 4;
                if (stop >= s.length) {
                    throw new PyJsonException("Invalid \\uXXXX escape", next - 1);
                }
                int code = hex4(next, stop);
                next = stop;
                if (Character.isHighSurrogate((char) code) && stop + 6 < s.length
                        && s[next] == '\\' && s[next + 1] == 'u') {
                    int low = hex4(next + 2, next + 6);
                    if (Character.isLowSurrogate((char) low)) {
                        code = Character.toCodePoint((char) code, (char) low);
                        stop += 6;
                    }
                }
                out.appendCodePoint(code);
                idx = stop;
            }
        }
    }

    /** Reads four hex digits from {@code from} (the {@code u} is at {@code from - 1} or {@code from - 2 - 1}). */
    private int hex4(int from, int to) throws PyJsonException {
        int value = 0;
        for (int i = from; i < to; i++) {
            int digit = Character.digit(s[i], 16);
            if (digit < 0 || s[i] > 'f') {
                throw new PyJsonException("Invalid \\uXXXX escape", to - 5);
            }
            value = (value << 4) | digit;
        }
        return value;
    }
}
