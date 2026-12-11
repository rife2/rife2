/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

public class TestUnreachableRoutes {
    private static List<String> warningsWhileSettingUp(Site site) {
        var messages = new ArrayList<String>();
        var handler = new Handler() {
            public void publish(LogRecord record) {
                messages.add(record.getMessage());
            }

            public void flush() {
            }

            public void close() {
            }
        };
        var logger = Logger.getLogger("rife.engine");
        logger.addHandler(handler);
        try {
            site.setup();
        } finally {
            logger.removeHandler(handler);
        }
        return messages;
    }

    @Test
    void testARouteEndingWithAPassThroughSuffixIsReported() {
        var messages = warningsWhileSettingUp(new Site() {
            public void setup() {
                get("/styles.css", c -> c.print("never reached"));
                get("/report.pdf", c -> c.print("reached"));
                get("/page", c -> c.print("reached"));
            }
        });

        assertTrue(messages.stream().anyMatch(message -> message.contains("'/styles.css'")), messages.toString());
        assertTrue(messages.stream().noneMatch(message -> message.contains("'/report.pdf'")), messages.toString());
        assertTrue(messages.stream().noneMatch(message -> message.contains("'/page'")), messages.toString());
    }
}
