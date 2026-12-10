package com.team.task_manager.controller.user.entity.request;

import com.team.task_manager.controller.user.entity.UserApiRole;
import jakarta.validation.constraints.NotNull;

public record UpdateUserRoleRequest(
        @NotNull(message = "Роль обязательна")
        UserApiRole role
) {
}
