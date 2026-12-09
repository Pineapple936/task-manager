package com.team.task_manager.service.tag;

import com.team.task_manager.controller.error.exception.tag.TagAccessDeniedException;
import com.team.task_manager.controller.error.exception.tag.TagNotFoundException;
import com.team.task_manager.controller.error.exception.tag.TagAlreadyExistsException;
import com.team.task_manager.repository.tag.TagRepository;
import com.team.task_manager.repository.tag.entity.TagWithOwnerDto;
import com.team.task_manager.repository.tag.entity.TagDto;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.service.tag.entity.TagScope;
import com.team.task_manager.service.user.UserService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TagService {
    private final TagRepository tagRepository;
    private final UserService userService;

    @Transactional
    public TagDto create(
            String name,
            Long userId
    ) {
        return tagRepository.create(name.strip(), userId)
                .orElseThrow(TagAlreadyExistsException::new);
    }

    @Transactional
    public void update(
            Long tagId,
            String name,
            Long userId
    ) {
        TagWithOwnerDto tag = findById(tagId);
        requireOwner(tag, userId);

        try {
            if (!tagRepository.update(tagId, name.strip())) {
                throw new TagNotFoundException(tagId);
            }
        } catch (DuplicateKeyException exception) {
            throw new TagAlreadyExistsException();
        }
    }

    @Transactional
    public void delete(
            Long tagId,
            Long userId
    ) {
        tagRepository.findById(tagId)
                .ifPresent(tag -> {
                    requireOwner(tag, userId);
                    tagRepository.deleteById(tagId);
                });
    }

    @Transactional(readOnly = true)
    public List<TagWithOwnerDto> findAll() {
        return tagRepository.findAll();
    }

    @Transactional(readOnly = true)
    public List<TagWithOwnerDto> findAll(
            Long userId,
            TagScope scope
    ) {
        return switch (scope) {
            case ASSIGNABLE -> tagRepository.findAll(userId);
            case VISIBLE -> tagRepository.findVisible(userId);
        };
    }

    @Transactional(readOnly = true)
    public void requireExists(
            Long tagId
    ) {
        if (!tagRepository.existsById(tagId)) {
            throw new TagNotFoundException(tagId);
        }
    }

    @Transactional(readOnly = true)
    public void requireAssignable(
            Long tagId,
            Long userId
    ) {
        TagWithOwnerDto tag = findById(tagId);
        if (tag.ownerUserId() == null || tag.ownerUserId()
                .equals(userId)) {
            return;
        }

        UserDto user = userService.findById(userId);
        if (user.role() != UserRole.ADMIN) {
            throw new TagAccessDeniedException(tagId);
        }
    }

    private void requireOwner(
            TagWithOwnerDto tag,
            Long userId
    ) {
        if (!userId.equals(tag.ownerUserId())) {
            throw new TagAccessDeniedException(tag.id());
        }
    }

    private TagWithOwnerDto findById(
            Long tagId
    ) {
        return tagRepository.findById(tagId)
                .orElseThrow(() -> new TagNotFoundException(tagId));
    }
}
