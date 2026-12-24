package com.izarooni.wkem.feature.console;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Keeps the most recent log lines in memory for the bridge
 */
class LogBuffer extends AbstractAppender {

    private static final int Capacity = 2000;
    private static final int MaxTextLength = 4000;
    private static final String LoggerName = "com.izarooni.wkem";

    // the login requests log what the user typed
    private static final Pattern Password = Pattern.compile("(password[(:]\\s*').*('\\))", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    // hex of a failed Login_Info (11), Player_Reconnect (18) or Game_Enter (25); the body has the password
    private static final Pattern PasswordPacket = Pattern.compile("\\b((?:0B|12|19) 00)(?: [0-9A-F]{2}){50,}");

    private static class Line {
        final long seq;
        final Map<String, Object> json;

        Line(long seq, Map<String, Object> json) {
            this.seq = seq;
            this.json = json;
        }
    }

    private static LogBuffer instance;

    private final ArrayDeque<Line> lines = new ArrayDeque<>();
    private long lastSeq;

    private LogBuffer() {
        super("BridgeLog", null, null, true, Property.EMPTY_ARRAY);
    }

    static synchronized LogBuffer install() {
        if (instance != null) return instance;
        LogBuffer buffer = new LogBuffer();
        buffer.start();

        LoggerContext context = (LoggerContext) LogManager.getContext(false);
        Configuration config = context.getConfiguration();
        LoggerConfig logger = config.getLoggerConfig(LoggerName);
        if (!logger.getName().equals(LoggerName) && !logger.getLevel().isLessSpecificThan(Level.INFO)) {
            // without log4j.xml only errors are logged, and unhandled packets are INFO
            logger = new LoggerConfig(LoggerName, Level.INFO, true);
            config.addLogger(LoggerName, logger);
        }
        logger.addAppender(buffer, null, null);
        context.updateLoggers();
        return instance = buffer;
    }

    static String redact(String text) {
        text = Password.matcher(text).replaceAll("$1***$2");
        return PasswordPacket.matcher(text).replaceAll("$1 (hidden, contains a password)");
    }

    @Override
    public void append(LogEvent event) {
        StringBuilder text = new StringBuilder(event.getMessage().getFormattedMessage());
        for (Throwable t = event.getThrown(); t != null; t = t.getCause()) {
            text.append("\n").append(t);
            StackTraceElement[] trace = t.getStackTrace();
            for (int i = 0; i < Math.min(5, trace.length); i++) text.append("\n  at ").append(trace[i]);
            if (t.getCause() == t) break;
        }
        String s = redact(text.toString());
        if (s.length() > MaxTextLength) s = s.substring(0, MaxTextLength) + "...";

        Map<String, Object> json = new LinkedHashMap<>();
        synchronized (this) {
            json.put("seq", ++lastSeq);
            json.put("time", event.getTimeMillis());
            json.put("level", event.getLevel().name());
            json.put("logger", event.getLoggerName().substring(event.getLoggerName().lastIndexOf('.') + 1));
            json.put("text", s);
            lines.add(new Line(lastSeq, json));
            if (lines.size() > Capacity) lines.remove();
        }
    }

    /**
     * @param since sequence number of the last line already seen; null for the most recent lines
     * @return lines oldest first. "next" is the since for the following call
     */
    synchronized Map<String, Object> get(Long since, int limit) {
        List<Object> list = new ArrayList<>();
        long from = since == null ? lastSeq - limit : since;
        long next = Math.min(from, lastSeq);
        long lost = 0;
        if (!lines.isEmpty() && since != null) lost = Math.max(0, lines.peek().seq - 1 - since);
        for (Line line : lines) {
            if (line.seq <= from) continue;
            if (list.size() == limit) break;
            list.add(line.json);
            next = line.seq;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("lines", list);
        result.put("next", Math.max(0, next));
        result.put("more", next < lastSeq);
        result.put("lost", lost);
        return result;
    }
}
