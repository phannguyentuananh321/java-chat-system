package edu.hcmus.chat.common.protocol.frame;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The "-Name: Value" lines of a frame.
 * Names are case-insensitive ("body-length" finds "Body-Length"), and the
 * original spelling and order are kept so a frame is written back the same way.
 */
public class ApHeaders {

    // key: lower-case name, value: {original name, value}
    private final Map<String, String[]> entries = new LinkedHashMap<>();

    public ApHeaders set(String name, String value) {
        if (name == null || name.isBlank() || name.contains(":") || hasLineBreak(name)) {
            throw new IllegalArgumentException("Invalid header name: " + name);
        }
        if (value == null || hasLineBreak(value)) {
            throw new IllegalArgumentException("Header value must be one line: " + name);
        }
        String cleanName = name.trim(); // "-Name : value" is the same header as "-Name: value"
        entries.put(cleanName.toLowerCase(), new String[]{cleanName, value.trim()});
        return this;
    }

    public ApHeaders set(String name, long value) {
        return set(name, Long.toString(value));
    }

    /**
     * Returns null when the header is missing.
     */
    public String get(String name) {
        String[] entry = entries.get(name.trim().toLowerCase());
        return entry == null ? null : entry[1];
    }

    /**
     * Returns defaultValue when the header is missing; throws when it isn't a number.
     */
    public long getLong(String name, long defaultValue) {
        String value = get(name);
        if (value == null) {
            return defaultValue;
        }
        return Long.parseLong(value);
    }

    public boolean has(String name) {
        return entries.containsKey(name.trim().toLowerCase());
    }

    public void remove(String name) {
        entries.remove(name.trim().toLowerCase());
    }

    /**
     * Header names in the order they were added, original spelling.
     */
    public List<String> names() {
        List<String> names = new ArrayList<>();
        for (String[] entry : entries.values()) {
            names.add(entry[0]);
        }
        return Collections.unmodifiableList(names);
    }

    private static boolean hasLineBreak(String text) {
        return text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0;
    }

    @Override
    public String toString() {
        StringBuilder text = new StringBuilder();
        for (String[] entry : entries.values()) {
            text.append('-').append(entry[0]).append(": ").append(entry[1]).append('\n');
        }
        return text.toString();
    }
}
