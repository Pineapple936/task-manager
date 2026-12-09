package com.team.task_manager.controller.user;

import com.team.task_manager.controller.user.entity.UserMapper;
import com.team.task_manager.controller.user.entity.response.UserSearchResponse;
import com.team.task_manager.service.user.UserService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
@Validated
public class UserController {
    private final UserService userService;
    private final UserMapper userMapper;

    @GetMapping("/search")
    public List<UserSearchResponse> searchUsers(
            @RequestParam("query")
            @NotBlank
            @Size(
                    max = 50,
                    message = "Поисковый запрос должен содержать не больше 50 символов"
            )
            @Pattern(
                    regexp = "[^\\x00]*",
                    message = "Текст не должен содержать нулевой символ"
            )
            String query
    ) {
        return userService.searchUsers(query)
                .stream()
                .map(userMapper::toSearchResponse)
                .toList();
    }
}
