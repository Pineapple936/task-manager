package com.team.task_manager.repository.user;

import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.repository.user.entity.UserRole;
import java.util.List;
import java.util.Optional;

public interface UserRepository {
    long count();

    List<UserDto> findAll();

    Optional<UserDto> findById(
            Long userId
    );

    Optional<UserDto> findByUsername(
            String username
    );

    UserDto create(
            String username
    );

    boolean updateRole(
            Long userId,
            UserRole role
    );

    void deleteById(
            Long userId
    );
}
