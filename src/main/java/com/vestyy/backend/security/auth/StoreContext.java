package com.vestyy.backend.security.auth;

import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.store.StoreRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Resolves an untrusted request header only after verifying the authenticated owner or manager. */
public final class StoreContext {
    public static final String HEADER = "X-Store-Id";
    public static final String ACTIVE_STORE_ATTRIBUTE = StoreContext.class.getName() + ".activeStore";

    private StoreContext() {}

    public static Store resolve(HttpServletRequest request, User user, StoreRepository stores) {
        List<String> values = Collections.list(request.getHeaders(HEADER));
        if (values.isEmpty()) {
            return null;
        }
        if (values.size() != 1 || stores == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Store access denied");
        }
        try {
            String value = values.getFirst();
            UUID id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Store access denied");
            }
            return stores.findByIdAndOwnerId(id, user.getId())
                    .or(() -> stores.findAccessible(id, user.getId()))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Store access denied"));
        } catch (IllegalArgumentException invalidId) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Store access denied");
        }
    }
}
