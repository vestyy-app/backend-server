package com.vestyy.backend.security.auth.annotations;

import java.lang.annotation.*;

/** Requires a current authenticated PRO account, checked against the database. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface ProRequired {
    /** Require an owned store selected with X-Store-Id, in addition to a PRO account. */
    boolean storeRequired() default false;
}
