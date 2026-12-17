package com.vestyy.backend.security.auth.annotations;

import com.vestyy.backend.entity.store.StoreCapability;
import java.lang.annotation.*;

/**
 * Authorize the store named by a path parameter, or the selected store when no path ID is present.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface CanManageStore {
    StoreCapability value() default StoreCapability.MANAGE_STORE;

    String storeIdParameter() default "id";
}
