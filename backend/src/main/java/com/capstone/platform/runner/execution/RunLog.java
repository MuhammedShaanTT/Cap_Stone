package com.capstone.platform.runner.execution;

import java.time.Instant;

/**
 * Plain-text, timestamped log collected for a single run and stored as a LOG artifact.
 */
public class RunLog {

    private final StringBuilder buffer = new StringBuilder();

    public synchronized void info(String message) {
        append("INFO ", message);
    }

    public synchronized void error(String message) {
        append("ERROR", message);
    }

    private void append(String level, String message) {
        buffer.append(Instant.now()).append(' ').append(level).append(' ').append(message).append('\n');
    }

    @Override
    public synchronized String toString() {
        return buffer.toString();
    }
}
