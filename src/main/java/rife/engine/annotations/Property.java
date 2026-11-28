/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine.annotations;

import java.lang.annotation.*;

/**
 * Declares a property.
 * <p>
 * A property that isn't set, or that has an empty value, leaves the field
 * as it is, so it keeps its initial value.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.0
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD})
@Documented
public @interface Property {
    /**
     * The name of the parameter.
     *
     * @since 1.0
     */
    String value() default "";
}
