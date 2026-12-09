package com.team.task_manager.repository.user.credentials;

import com.team.task_manager.repository.user.credentials.entity.UserCredentialsDto;
import java.util.Optional;

public interface UserCredentialsRepository {
    Optional<UserCredentialsDto> findByUserId(
            Long userId
    );

    void create(
            Long userId,
            String passwordHash
    );
}
