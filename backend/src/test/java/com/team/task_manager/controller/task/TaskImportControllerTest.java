package com.team.task_manager.controller.task;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.team.task_manager.controller.error.GlobalExceptionHandler;
import com.team.task_manager.controller.task.entity.TaskMapper;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.repository.task.TaskRepository;
import com.team.task_manager.service.security.entity.AuthenticatedUser;
import com.team.task_manager.service.task.TaskMemberService;
import com.team.task_manager.service.task.TaskService;
import com.team.task_manager.service.task.TaskImportService;
import com.team.task_manager.service.task.TaskImportValidator;
import com.team.task_manager.service.task.importer.CsvTaskImporter;
import com.team.task_manager.service.task.importer.JsonTaskImporter;
import com.team.task_manager.service.user.UserService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

class TaskImportControllerTest {
    private final TaskService taskService = mock(TaskService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var importService = new TaskImportService(
                List.of(
                        new CsvTaskImporter(), new JsonTaskImporter(
                                JsonMapper.builder()
                                        .findAndAddModules()
                                        .build()
                        )
                ),
                new TaskImportValidator(),
                taskService,
                mock(UserService.class),
                mock(TaskRepository.class)
        );
        mvc = createMvc(importService);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(
                                new AuthenticatedUser(
                                        10L,
                                        "egor",
                                        UserRole.USER
                                ), null, List.of()
                        )
                );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // Проверяет ответ 201 без тела при импорте JSON и CSV
    @Test
    void returnsCreatedWithoutBodyForBothFormats() throws Exception {
        mvc.perform(
                multipart("/tasks/import").file(
                        file(
                                "tasks.json",
                                "[{\"name\":\"A\",\"description\":null,\"priority\":1,\"deadline\":null,\"estimatedDurationMinutes\":null}]"
                        )
                )
        )
                .andExpect(status().isCreated())
                .andExpect(content().string(""));
        mvc.perform(
                multipart("/tasks/import").file(
                        file(
                                "tasks.csv",
                                "name,description,priority,deadline,estimatedDurationMinutes\nA,,1,,"
                        )
                )
        )
                .andExpect(status().isCreated())
                .andExpect(content().string(""));
        verify(taskService, times(2)).createAll(
                argThat(
                        tasks -> tasks.size() == 1 && tasks.getFirst()
                                .status() == TaskStatus.planned && tasks.getFirst()
                                        .description()
                                        .equals("")
                ), eq(10L)
        );
    }

    // Проверяет отказ от всего импорта при ошибке в одной задаче
    @Test
    void returnsRecordErrorsAndDoesNotSaveValidTasksEither() throws Exception {
        mvc.perform(
                multipart("/tasks/import").file(
                        file(
                                "tasks.json",
                                """
                                        [{"name":"Верная","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null},
                                         {"name":"","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null}]
                                        """
                        )
                )
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("IMPORT_VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value(containsString("JSON[1]")))
                .andExpect(
                        jsonPath("$.message")
                                .value(containsString("name: Название не должно быть пустым"))
                )
                .andExpect(jsonPath("$.items").doesNotExist());
        verifyNoInteractions(taskService);
    }

    // Проверяет номер ошибочной строки CSV и отсутствие сохранения
    @Test
    void reportsCsvLineAndDoesNotSaveTasks() throws Exception {
        mvc.perform(
                multipart("/tasks/import").file(
                        file(
                                "tasks.csv",
                                "name,description,priority,deadline,estimatedDurationMinutes\nA,,1,,\nB,,invalid,,"
                        )
                )
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("CSV, строка 3")))
                .andExpect(jsonPath("$.message").value(containsString("priority:")))
                .andExpect(jsonPath("$.items").doesNotExist());
        verifyNoInteractions(taskService);
    }

    // Проверяет возврат всех ошибок импорта одним сообщением без сохранения
    @Test
    void returnsAllErrorsInOneMessageWithoutSaving() throws Exception {
        mvc.perform(multipart("/tasks/import").file(file("tasks.csv", """
                name,description,priority,deadline,estimatedDurationMinutes
                Верная,,1,,
                ,,11,,
                ,,1,,
                """)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("IMPORT_VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value(containsString("CSV, строка 3")))
                .andExpect(jsonPath("$.message").value(containsString("CSV, строка 3: name:")))
                .andExpect(jsonPath("$.message").value(containsString("CSV, строка 3: priority:")))
                .andExpect(jsonPath("$.message").value(containsString("priority:")))
                .andExpect(jsonPath("$.message").value(containsString("CSV, строка 4")))
                .andExpect(jsonPath("$.message").value(containsString("name:")))
                .andExpect(jsonPath("$.items").doesNotExist());
        verifyNoInteractions(taskService);
    }

    // Проверяет отказ при отсутствии файла или пустом файле
    @Test
    void rejectsMissingAndEmptyFiles() throws Exception {
        mvc.perform(multipart("/tasks/import"))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/tasks/import").file(file("tasks.json", "")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(taskService);
    }

    // Проверяет отказ от всего импорта при неверной длительности одной задачи
    @Test
    void rejectsEntireImportWhenEstimatedDurationIsInvalid() throws Exception {
        mvc.perform(
                multipart("/tasks/import").file(
                        file(
                                "tasks.json",
                                """
                                        [{"name":"Первая","description":null,"priority":5,"deadline":null,"estimatedDurationMinutes":90},
                                         {"name":"Вторая","description":null,"priority":5,"deadline":null,"estimatedDurationMinutes":0}]
                                        """
                        )
                )
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("IMPORT_VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value(containsString("JSON[1]")))
                .andExpect(jsonPath("$.message").value(containsString("estimatedDurationMinutes")));
        verifyNoInteractions(taskService);
    }

    // Проверяет 500 без внутренних подробностей, если для известного типа нет
    // импортера
    @Test
    void returnsServerErrorWhenImporterIsNotRegistered() throws Exception {
        var importService = new TaskImportService(
                List.of(),
                new TaskImportValidator(),
                taskService,
                mock(UserService.class),
                mock(TaskRepository.class)
        );
        var misconfiguredMvc = createMvc(importService);

        misconfiguredMvc.perform(
                multipart("/tasks/import").file(
                        file(
                                "tasks.json",
                                "[{\"name\":\"A\",\"description\":null,\"priority\":1,\"deadline\":null,\"estimatedDurationMinutes\":null}]"
                        )
                )
        )
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("Внутренняя ошибка сервера"));
        verifyNoInteractions(taskService);
    }

    // Проверяет, что неизвестное расширение остаётся ошибкой пользователя с ответом
    // 400
    @Test
    void returnsBadRequestForUnsupportedExtension() throws Exception {
        mvc.perform(multipart("/tasks/import").file(file("tasks.xml", "<tasks/>")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("IMPORT_VALIDATION_ERROR"));
        verifyNoInteractions(taskService);
    }

    // Проверяет отказ от всего файла, если во второй задаче отсутствует
    // nullable-поле
    @Test
    void rejectsEntireImportWhenNullableFieldIsMissing() throws Exception {
        mvc.perform(
                multipart("/tasks/import").file(
                        file(
                                "tasks.json",
                                """
                                        [{"name":"Первая","description":null,"priority":1,"deadline":null,"estimatedDurationMinutes":null},
                                         {"name":"Вторая","description":null,"priority":2,"estimatedDurationMinutes":null}]
                                        """
                        )
                )
        )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("IMPORT_VALIDATION_ERROR"));
        mvc.perform(multipart("/tasks/import").file(file("tasks.csv", """
                name,description,priority,deadline,estimatedDurationMinutes
                Первая,,1,,
                Вторая,,2,
                """)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("IMPORT_VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value(containsString("CSV, строка 3")));
        verifyNoInteractions(taskService);
    }

    private MockMvc createMvc(
            TaskImportService importService
    ) {
        return MockMvcBuilders.standaloneSetup(
                new TaskController(
                        taskService,
                        mock(TaskMemberService.class),
                        new TaskMapper(),
                        importService
                )
        )
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
    }

    private static MockMultipartFile file(
            String filename,
            String content
    ) {
        return new MockMultipartFile(
                "file",
                filename,
                "application/octet-stream",
                content.getBytes(StandardCharsets.UTF_8)
        );
    }
}
