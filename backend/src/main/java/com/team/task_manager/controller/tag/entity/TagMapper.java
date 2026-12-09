package com.team.task_manager.controller.tag.entity;

import com.team.task_manager.controller.tag.entity.response.TagWithOwnerResponse;
import com.team.task_manager.controller.tag.entity.response.TagResponse;
import com.team.task_manager.repository.tag.entity.TagWithOwnerDto;
import com.team.task_manager.repository.tag.entity.TagDto;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class TagMapper {

    public TagResponse toResponse(
            TagDto tag
    ) {
        return new TagResponse(
                tag.id(),
                tag.name(),
                tag.ownerUserId()
        );
    }

    public List<TagResponse> toResponse(
            List<TagWithOwnerDto> tags
    ) {
        return tags.stream()
                .map(
                        tag -> new TagResponse(
                                tag.id(),
                                tag.name(),
                                tag.ownerUserId()
                        )
                )
                .toList();
    }

    public List<TagWithOwnerResponse> toWithOwnerResponse(
            List<TagWithOwnerDto> tags
    ) {
        return tags.stream()
                .map(
                        tag -> new TagWithOwnerResponse(
                                tag.id(),
                                tag.name(),
                                tag.ownerUserId(),
                                tag.ownerUsername()
                        )
                )
                .toList();
    }
}
