package com.izarooni.wkem.feature.console;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Just enough JSON for the bridge: objects are Maps, arrays are Lists, numbers are Long or Double
 */
class Json {

    static class ParseException extends Exception {
        ParseException(String message) {
            super(message);
        }
    }

    private static final int MaxDepth = 32;

    private final String s;
    private int i;

    private Json(String s) {
        this.s = s;
    }

    static Object parse(String text) throws ParseException {
        Json json = new Json(text);
        Object value = json.readValue(0);
        json.skipSpace();
        if (json.i != text.length()) throw json.error("unexpected text after the value");
        return value;
    }

    static String write(Object value) {
        StringBuilder sb = new StringBuilder();
        write(sb, value);
        return sb.toString();
    }

    private static void write(StringBuilder sb, Object value) {
        if (value instanceof Map) {
            sb.append('{');
            String separator = "";
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                sb.append(separator);
                writeString(sb, String.valueOf(e.getKey()));
                sb.append(':');
                write(sb, e.getValue());
                separator = ",";
            }
            sb.append('}');
        } else if (value instanceof Iterable) {
            sb.append('[');
            String separator = "";
            for (Object o : (Iterable<?>) value) {
                sb.append(separator);
                write(sb, o);
                separator = ",";
            }
            sb.append(']');
        } else if (value == null || value instanceof Boolean) {
            sb.append(value);
        } else if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            sb.append(Double.isNaN(d) || Double.isInfinite(d) ? "null" : value.toString());
        } else {
            writeString(sb, value.toString());
        }
    }

    private static void writeString(StringBuilder sb, String value) {
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c == '\n') sb.append("\\n");
            // everything that isn't plain ASCII is escaped so that a peer's encoding never matters
            else if (c < ' ' || c > '~') sb.append(String.format("\\u%04x", (int) c));
            else sb.append(c);
        }
        sb.append('"');
    }

    private ParseException error(String message) {
        return new ParseException(message + " at " + i);
    }

    private void skipSpace() {
        while (i < s.length() && " \t\r\n".indexOf(s.charAt(i)) >= 0) i++;
    }

    private char peek() throws ParseException {
        skipSpace();
        if (i >= s.length()) throw error("unexpected end");
        return s.charAt(i);
    }

    private void expect(char c) throws ParseException {
        if (peek() != c) throw error("expected '" + c + "'");
        i++;
    }

    private Object readValue(int depth) throws ParseException {
        if (depth > MaxDepth) throw error("nested too deeply");
        char c = peek();
        if (c == '{') {
            i++;
            Map<String, Object> map = new LinkedHashMap<>();
            if (peek() == '}') {
                i++;
                return map;
            }
            while (true) {
                if (peek() != '"') throw error("expected a key");
                String key = readString();
                expect(':');
                map.put(key, readValue(depth + 1));
                if (peek() == '}') {
                    i++;
                    return map;
                }
                expect(',');
            }
        } else if (c == '[') {
            i++;
            List<Object> list = new ArrayList<>();
            if (peek() == ']') {
                i++;
                return list;
            }
            while (true) {
                list.add(readValue(depth + 1));
                if (peek() == ']') {
                    i++;
                    return list;
                }
                expect(',');
            }
        } else if (c == '"') {
            return readString();
        }
        int start = i;
        while (i < s.length() && ",]} \t\r\n".indexOf(s.charAt(i)) < 0) i++;
        String word = s.substring(start, i);
        switch (word) {
            case "true":
                return true;
            case "false":
                return false;
            case "null":
                return null;
        }
        if (!word.matches("-?(0|[1-9]\\d*)(\\.\\d+)?([eE][-+]?\\d+)?")) {
            i = start;
            throw error("unexpected text");
        }
        try {
            return Long.valueOf(word);
        } catch (NumberFormatException e) {
            return Double.valueOf(word);
        }
    }

    private String readString() throws ParseException {
        i++;
        StringBuilder sb = new StringBuilder();
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '"') return sb.toString();
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            if (i >= s.length()) break;
            c = s.charAt(i++);
            int simple = "\"\\/bfnrt".indexOf(c);
            if (simple >= 0) {
                sb.append("\"\\/\b\f\n\r\t".charAt(simple));
            } else if (c == 'u' && i + 4 <= s.length() && s.substring(i, i + 4).matches("[0-9a-fA-F]{4}")) {
                sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                i += 4;
            } else {
                throw error("bad escape");
            }
        }
        throw error("unterminated string");
    }
}
