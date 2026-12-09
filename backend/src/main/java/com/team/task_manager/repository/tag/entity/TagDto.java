package com.team.task_manager.repository.tag.entity;

public record TagDto(
        Long id,
        String name,
        Long ownerUserId
) {
}
