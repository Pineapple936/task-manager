package com.team.task_manager.controller.auth.entity.response;

import com.team.task_manager.controller.user.entity.UserApiRole;

public record UserResponse(
        Long id,
        String username,
        UserApiRole role
) {
}
