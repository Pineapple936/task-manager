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
                regexp = "[^\\x00]*",
                message = "Текст не должен содержать нулевой символ"
        )
        String username,
        @NotBlank(message = "Пароль не должен быть пустым")
        @Size(
                min = 8,
                max = 32,
                message = "Пароль должен содержать от 8 до 32 символов"
        )
        @Pattern(
                regexp = "[\\x20-\\x7EА-Яа-яЁё]*",
                message = "Допустимы только русские и английские буквы, цифры, пробелы и стандартные спецсимволы"
        )
        String password
) {
    public RegisterRequest {
        if (username != null) {
            username = username.strip();
        }
    }
}
