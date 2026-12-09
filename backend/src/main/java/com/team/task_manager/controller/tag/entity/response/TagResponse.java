package com.team.task_manager.controller.tag.entity.response;

public record TagResponse(
        Long id,
        String name,
        Long ownerUserId
) {
}
