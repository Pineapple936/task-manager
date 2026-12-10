package com.team.task_manager.controller.user;

import com.team.task_manager.controller.auth.entity.AuthMapper;
import com.team.task_manager.controller.auth.entity.request.RegisterRequest;
import com.team.task_manager.controller.auth.entity.response.UserResponse;
import com.team.task_manager.controller.user.entity.UserMapper;
import com.team.task_manager.controller.user.entity.request.UpdateUserRoleRequest;
import com.team.task_manager.service.user.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/users")
@RequiredArgsConstructor
@Validated
public class AdminUserController {
    private final UserService userService;
    private final AuthMapper authMapper;
    private final UserMapper userMapper;

    @GetMapping
    public List<UserResponse> findAll() {
        return userService.findAll()
                .stream()
                .map(authMapper::toResponse)
                .toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse create(
            @Valid
            @RequestBody
            RegisterRequest request
    ) {
        return authMapper.toResponse(userService.create(authMapper.toDto(request)));
    }

    @PutMapping("/{userId}/role")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateRole(
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор пользователя должен быть положительным"
            )
            Long userId,
            @Valid
            @RequestBody
            UpdateUserRoleRequest request
    ) {
        userService.updateRole(userId, userMapper.toRole(request.role()));
    }

    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор пользователя должен быть положительным"
            )
            Long userId
    ) {
        userService.delete(userId);
    }
}
