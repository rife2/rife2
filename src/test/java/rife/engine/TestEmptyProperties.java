/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import org.junit.jupiter.api.Test;
import rife.engine.annotations.Property;
import rife.test.MockConversation;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class TestEmptyProperties {
    public static class InjectedProperties implements Element {
        @Property int port = 8080;
        @Property boolean flag = true;
        @Property String name = "initial";

        public void process(Context c) {
            c.print(port + " " + flag + " " + name);
        }
    }

    @Test
    void testInjectedEmptyPropertiesKeepInitialValues() {
        var m = new MockConversation(new Site() {
            public void setup() {
                properties().put("port", "");
                properties().put("flag", "");
                properties().put("name", "");
                get("/injected", InjectedProperties.class);
            }
        });
        assertEquals("8080 true initial", m.doRequest("/injected").getText());
    }

    @Test
    void testInjectedPropertiesWithValues() {
        var m = new MockConversation(new Site() {
            public void setup() {
                properties().put("port", "9090");
                properties().put("flag", "false");
                properties().put("name", "configured");
                get("/injected", InjectedProperties.class);
            }
        });
        assertEquals("9090 false configured", m.doRequest("/injected").getText());
    }

    @Test
    void testHasPropertyWithEmptyValue() {
        var m = new MockConversation(new Site() {
            public void setup() {
                properties().put("empty", "");
                properties().put("text", "value");
                get("/has", c -> c.print(c.hasProperty("empty") + " " + c.hasProperty("text") + " " +
                                         c.hasProperty("missing") + " '" + c.property("empty") + "'"));
            }
        });
        assertEquals("false true false ''", m.doRequest("/has").getText());
    }
}
