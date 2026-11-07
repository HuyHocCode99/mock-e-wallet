package com.mockwallet.infrastructure.common.response;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * OpenAPI documentation only, no runtime effect. An idempotent write returns the stored JSON as
 * ResponseEntity&lt;JsonNode&gt;, which tells springdoc nothing; this says what that body is:
 * ApiResponse{code, message, data} with data of type {@link #value()}, sent with {@link #status()}
 * (a replay returns the same status and body). Read by OpenApiConfig.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface ApiData {

    /** Type of ApiResponse.data; Object.class for a small ad-hoc object (a Map). */
    Class<?> value() default Object.class;

    /** HTTP status of the first, successful execution. */
    int status() default 200;
}
