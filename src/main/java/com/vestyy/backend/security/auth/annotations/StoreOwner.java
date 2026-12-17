package com.vestyy.backend.security.auth.annotations;

import java.lang.annotation.*;

/** Require ownership of the store identified by the path, or the selected store. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface StoreOwner {
    String storeIdParameter() default "id";
}
