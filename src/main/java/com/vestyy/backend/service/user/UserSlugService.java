package com.vestyy.backend.service.user;

import com.vestyy.backend.repository.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserSlugService {
    private final UserRepository users;

    /** The database lock serializes allocation until the new user's transaction commits. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String allocate(String firstName, String lastName) {
        users.lockSlugAllocation();
        String base = UserSlugs.base(firstName, lastName);
        String candidate = base;
        for (int suffix = 2; users.existsBySlug(candidate); suffix++) {
            candidate = base + "-" + suffix;
        }
        return candidate;
    }
}
