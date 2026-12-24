/*
 * Copyright 2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import org.junit.jupiter.api.Test;
import rife.test.MockConversation;
import rife.validation.Validation;

import java.time.*;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class TestDatesAndJson {
    public static class Visit extends Validation {
        private LocalDate day_;

        public void setDay(LocalDate day) {
            day_ = day;
        }

        public LocalDate getDay() {
            return day_;
        }
    }

    public record Product(int id, String name) {
    }

    @Test
    void testDateParameters() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/", c -> c.print(c.parameterLocalDate("d") + " " + c.parameterLocalDate("d", LocalDate.EPOCH)
                    + " " + c.parameterLocalDateTime("dt") + " " + c.parameterLocalDateTime("dt", LocalDate.EPOCH.atStartOfDay())
                    + " " + c.parameterLocalTime("t") + " " + c.parameterLocalTime("t", LocalTime.NOON)));
            }
        });
        assertEquals("2026-12-24 2026-12-24 2026-12-24T18:30 2026-12-24T18:30 18:30 18:30", conversation.doRequest("/?d=2026-12-24&dt=2026-12-24T18:30&t=18:30").getText());
        assertEquals("null 1970-01-01 null 1970-01-01T00:00 null 12:00", conversation.doRequest("/").getText());
        assertEquals("null 1970-01-01 null 1970-01-01T00:00 null 12:00", conversation.doRequest("/?d=2026-02-30&dt=2026-12-24&t=").getText());
    }

    @Test
    void testBeanFromADateField() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/", c -> {
                    var visit = c.parametersBean(Visit.class);
                    c.print(visit.getDay() + " " + visit.getValidationErrors().size());
                });
            }
        });
        assertEquals("2026-12-24 0", conversation.doRequest("/?day=2026-12-24").getText());
        assertEquals("null 1", conversation.doRequest("/?day=2026-02-30").getText());
    }

    @Test
    void testPrintJson() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/list", c -> c.printJson(List.of(new Product(1, "caf\u00e9"))));
                get("/missing", c -> {
                    c.setStatus(404);
                    c.setContentType("application/problem+json");
                    c.printJson(Map.of("title", "None"));
                });
                get("/null", c -> c.printJson(null));
            }
        });
        var list = conversation.doRequest("/list");
        assertEquals("[{\"id\":1,\"name\":\"caf\u00e9\"}]", list.getText());
        assertTrue(list.getContentType().startsWith("application/json"), list.getContentType());
        var missing = conversation.doRequest("/missing");
        assertEquals(404, missing.getStatus());
        assertEquals("{\"title\":\"None\"}", missing.getText());
        assertTrue(missing.getContentType().startsWith("application/problem+json"), missing.getContentType());
        assertEquals("null", conversation.doRequest("/null").getText());
    }
}
