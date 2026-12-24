/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.instrument;

import org.junit.jupiter.api.Test;
import rife.engine.Site;
import rifeworkflowtests.CountdownWork;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class TestRifeTransformer {
    private static final List<ClassFileTransformer> TRANSFORMERS = List.of(
        new InitialTransformer(), new EngineContinuationsTransformer(), new WorkflowContinuationsTransformer(),
        new MetaDataTransformer(), new LazyLoadTransformer(), new FinalTransformer());

    private static byte[] classBytes(Class<?> klass)
    throws Exception {
        try (var stream = klass.getResourceAsStream("/" + klass.getName().replace('.', '/') + ".class")) {
            return stream.readAllBytes();
        }
    }

    // anything else than null makes Java treat the class as changed by the agent
    @Test
    void testUnchangedClassesAnswerNull()
    throws Exception {
        for (var klass : new Class<?>[]{String.class, Site.class, CountdownWork.Types.class}) {
            for (var transformer : TRANSFORMERS) {
                assertNull(transformer.transform(getClass().getClassLoader(), klass.getName().replace('.', '/'), null, null, classBytes(klass)),
                    transformer.getClass().getSimpleName() + " " + klass.getName());
            }
        }
    }

    @Test
    void testChangedClassesAnswerTheirBytes()
    throws Exception {
        var original = new byte[]{0};
        var changed = new byte[]{1};
        var transformer = new RifeTransformer() {
            protected byte[] transformRife(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain, byte[] buffer) {
                return changed;
            }
        };
        assertSame(changed, transformer.transform(null, "example/Changed", null, null, original));
        assertNull(transformer.transform(null, "java/lang/String", null, null, original));
    }
}
