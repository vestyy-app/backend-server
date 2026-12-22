package com.vestyy.backend.security.auth;

import com.vestio.common.error.ResourceNotFoundException;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.repository.user.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Component providing access to the current authenticated user's context. It abstracts the
 * retrieval of user information from the security context, handling different types of
 * authentication principals (e.g., JWT from Cognito).
 */
@Component
@RequiredArgsConstructor
public class UserContext {

    private final UserRepository userRepository;

    /**
     * Returns the store already validated by request authentication; never resolves headers again.
     */
    public Store getActiveStore() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servlet)) {
            return null;
        }
        HttpServletRequest request = servlet.getRequest();
        return (Store) request.getAttribute(StoreContext.ACTIVE_STORE_ATTRIBUTE);
    }

    /**
     * Retrieves the email of the currently authenticated user. Supports both {@link Jwt} and {@link
     * String} principal types.
     *
     * @return The email address of the current user.
     * @throws RuntimeException if the principal type is unknown.
     */
    public String getCurrentUserEmail() {
        Object principal = getPrincipal();
        if (principal instanceof Jwt) {
            return getCurrentUser().getEmail();
        } else if (principal instanceof String email) {
            return email.toLowerCase(Locale.ROOT);
        }

        // Final fallback to authentication name
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getName() != null) {
            return auth.getName().toLowerCase(Locale.ROOT);
        }

        throw new RuntimeException("Unknown principal type: " + (principal != null ? principal.getClass() : "null"));
    }

    /**
     * Retrieves the unique identifier (sub) of the currently authenticated user from the JWT.
     *
     * @return The user ID (sub claim) or null if the principal is not a JWT.
     */
    public String getCurrentUserId() {
        Object principal = getPrincipal();
        if (principal instanceof Jwt) {
            // Cognito uses 'sub' for the user ID
            return ((Jwt) principal).getClaimAsString("sub");
        }
        return null;
    }

    /** Optional viewer identity comes only from Spring's authenticated principal, never request IDs. */
    public UUID getOptionalViewerId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!new AuthenticationTrustResolverImpl().isAuthenticated(authentication)) return null;
        if (authentication.getPrincipal() instanceof Jwt jwt) {
            try {
                UUID id = UUID.fromString(jwt.getSubject());
                return id.toString().equalsIgnoreCase(jwt.getSubject()) ? id : null;
            } catch (IllegalArgumentException | NullPointerException invalid) {
                return null;
            }
        }
        return userRepository
                .findByEmail(authentication.getName().toLowerCase(Locale.ROOT))
                .map(User::getId)
                .orElse(null);
    }

    public Instant getViewerAuthenticatedAt() {
        if (getPrincipal() instanceof Jwt jwt) {
            return jwt.hasClaim("auth_time") ? jwt.getClaimAsInstant("auth_time") : jwt.getIssuedAt();
        }
        return Instant.now();
    }

    /**
     * Retrieves a specific claim from the current user's JWT.
     *
     * @param claimName The name of the claim to retrieve.
     * @return The claim value as a String, or null if the principal is not a JWT.
     */
    public String getClaim(String claimName) {
        Object principal = getPrincipal();
        if (principal instanceof Jwt) {
            return ((Jwt) principal).getClaimAsString(claimName);
        }
        return null;
    }

    /**
     * Internal helper to safely retrieve the principal from the security context.
     *
     * @return The principal object or null if no authentication is present.
     */
    private Object getPrincipal() {
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            return null;
        }
        return SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }

    /**
     * Retrieves the {@link User} entity corresponding to the currently authenticated user.
     *
     * @return The User entity from the database.
     * @throws ResourceNotFoundException if the user is not found in the local database.
     */
    public User getCurrentUser() {
        Optional<User> user;
        if (getPrincipal() instanceof Jwt jwt) {
            String userId = jwt.getSubject();
            try {
                UUID id = UUID.fromString(userId);
                user = id.toString().equalsIgnoreCase(userId) ? userRepository.findById(id) : Optional.empty();
            } catch (IllegalArgumentException | NullPointerException exception) {
                user = Optional.empty();
            }
        } else {
            user = userRepository.findByEmail(getCurrentUserEmail());
        }
        return user.orElseThrow(
                () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "User not found"));
    }
}
