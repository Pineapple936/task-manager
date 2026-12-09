package com.team.task_manager.repository.user.credentials.entity;

public record UserCredentialsDto(
        Long userId,
        String passwordHash
) {
}
