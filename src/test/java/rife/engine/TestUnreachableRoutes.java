/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import org.junit.jupiter.api.Test;
import rife.config.RifeConfig;

import java.util.ArrayList;
import java.util.HashSet;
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
            site.deploy();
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

    @Test
    void testASuffixRemovedAfterTheRouteStillCounts() {
        var suffixes = RifeConfig.engine().getPassThroughSuffixes();
        try {
            var messages = warningsWhileSettingUp(new Site() {
                public void setup() {
                    get("/robots.txt", c -> c.print("reached"));
                    var without_txt = new HashSet<>(suffixes);
                    without_txt.remove("txt");
                    RifeConfig.engine().setPassThroughSuffixes(without_txt);
                }
            });

            assertTrue(messages.stream().noneMatch(message -> message.contains("'/robots.txt'")), messages.toString());
        } finally {
            RifeConfig.engine().setPassThroughSuffixes(suffixes);
        }
    }

    @Test
    void testAGroupedRouteIsReportedByItsFullPath() {
        var messages = warningsWhileSettingUp(new Site() {
            public void setup() {
                group(RESERVED_PATH_PREFIX.substring(0, RESERVED_PATH_PREFIX.length() - 1), new Router() {
                    public void setup() {
                        get("/mine", c -> c.print("shadowed"));
                    }
                });
                group("/files", new Router() {
                    public void setup() {
                        get("/styles.css", c -> c.print("never reached"));
                    }
                });
            }
        });

        assertTrue(messages.stream().anyMatch(message -> message.contains("'" + Router.RESERVED_PATH_PREFIX + "mine'")), messages.toString());
        assertTrue(messages.stream().anyMatch(message -> message.contains("'/files/styles.css'")), messages.toString());
    }
}
