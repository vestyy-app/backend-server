package com.vestyy.backend.service.user;

import com.vestyy.backend.dto.user.TourStatusDto;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.user.UserRepository;
import com.vestyy.backend.security.auth.UserContext;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class TourService {
    private final UserContext context;
    private final UserRepository users;

    @Transactional(readOnly = true)
    public TourStatusDto status() {
        return dto(context.getCurrentUser());
    }

    @Transactional
    public TourStatusDto complete(AccountType type) {
        User user = users.findForUpdateById(context.getCurrentUser().getId()).orElseThrow();
        if (type == AccountType.PRO && user.getAccountType() != AccountType.PRO)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "A Pro account is required");
        if (type == AccountType.PRO && user.getProTourCompletedAt() == null) user.setProTourCompletedAt(Instant.now());
        if (type == AccountType.REGULAR && user.getRegularTourCompletedAt() == null)
            user.setRegularTourCompletedAt(Instant.now());
        users.saveAndFlush(user);
        return dto(user);
    }

    private TourStatusDto dto(User user) {
        return new TourStatusDto(
                user.getId(),
                user.getAccountType(),
                user.getRegularTourCompletedAt() != null,
                user.getProTourCompletedAt() != null);
    }
}
