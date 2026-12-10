package com.team.task_manager.controller.user.entity;

import com.team.task_manager.controller.user.entity.response.UserSearchResponse;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.repository.user.entity.UserRole;
import org.springframework.stereotype.Component;

@Component
public class UserMapper {
    public UserRole toRole(
            UserApiRole role
    ) {
        return UserRole.valueOf(role.name());
    }

    public UserSearchResponse toSearchResponse(
            UserDto user
    ) {
        return new UserSearchResponse(
                user.id(),
                user.username()
        );
    }
}
