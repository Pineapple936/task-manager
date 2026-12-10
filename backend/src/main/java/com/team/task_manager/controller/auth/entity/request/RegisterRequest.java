package com.team.task_manager.controller.auth.entity.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank(message = "Имя пользователя не должно быть пустым")
        @Size(
                max = 50,
                message = "Имя пользователя должно содержать не больше 50 символов"
        )
        @Pattern(
                regexp = "[A-Za-z0-9._-]+",
                message = "Логин может содержать только английские буквы, цифры и символы . _ -"
        )
        String username,
        @NotBlank(message = "Пароль не должен быть пустым")
        @Size(
                min = 8,
                max = 32,
                message = "Пароль должен содержать от 8 до 32 символов"
        )
        @Pattern(
                regexp = "(?=.*[a-z])(?=.*[A-Z])(?=.*[0-9])(?=.*[^A-Za-z0-9])[\\x21-\\x7E]+",
                message = "Используйте только английские буквы, цифры и знаки с английской клавиатуры, например !, @ или #. "
                        + "В пароле должны быть хотя бы одна большая буква (A), одна маленькая (a), цифра и знак. "
                        + "Пробелы и эмодзи использовать нельзя"
        )
        String password
) {
    public RegisterRequest {
        if (username != null) {
            username = username.strip();
        }
    }
}
