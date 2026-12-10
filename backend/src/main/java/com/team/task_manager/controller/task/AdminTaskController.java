package com.team.task_manager.controller.task;

import com.team.task_manager.controller.entity.response.AlgorithmResponse;
import com.team.task_manager.controller.task.entity.TaskMapper;
import com.team.task_manager.controller.task.entity.request.CreateAdminTaskRequest;
import com.team.task_manager.controller.task.entity.request.TaskListRequest;
import com.team.task_manager.controller.task.entity.request.UpdateTaskRequest;
import com.team.task_manager.controller.task.entity.response.TaskDetailsResponse;
import com.team.task_manager.controller.task.entity.response.TaskListItemResponse;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.service.task.TaskMemberService;
import com.team.task_manager.service.task.TaskService;
import com.team.task_manager.service.task.TaskImportService;
import com.team.task_manager.service.security.entity.AuthenticatedUser;
import com.team.task_manager.service.task.entity.sort.SortAlgorithm;
import com.team.task_manager.service.task.entity.sort.TopNAlgorithm;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/admin/tasks")
@RequiredArgsConstructor
@Validated
public class AdminTaskController {
    private final TaskService taskService;
    private final TaskMemberService taskMemberService;
    private final TaskMapper taskMapper;
    private final TaskImportService taskImportService;

    @PostMapping(
            value = "/import",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    @ResponseStatus(HttpStatus.CREATED)
    public void importTasks(
            @RequestParam("file")
            MultipartFile file
    ) {
        taskImportService.importTasksForUsers(file);
    }

    @GetMapping
    public AlgorithmResponse<List<TaskListItemResponse>> findAll(
            @RequestParam(required = false)
            List<@NotNull(message = "Идентификатор пользователя обязателен") @Min(
                    value = 1,
                    message = "Идентификатор пользователя должен быть положительным"
            ) Long> userIds,
            @RequestParam(required = false)
            @Size(
                    max = 255,
                    message = "Поисковый запрос должен содержать не больше 255 символов"
            )
            @Pattern(
                    regexp = "[^\\x00]*",
                    message = "Текст не должен содержать нулевой символ"
            )
            String query,
            @Valid
            @ModelAttribute
            TaskListRequest request,
            @RequestParam(defaultValue = "MERGE")
            SortAlgorithm algorithm,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        var result = taskService.findAll(
                user.id(), userIds, taskMapper.toFilterCriteria(request, query), request.sortBy(),
                request.direction(), algorithm
        );
        var members = taskMemberService.findAllByTaskIds(
                result.result()
                        .stream()
                        .map(TaskDto::id)
                        .toList(),
                user.id()
        );
        return taskMapper.toListResponse(result, members, user.id());
    }

    @GetMapping("/top-priority")
    public AlgorithmResponse<List<TaskListItemResponse>> getTopNPriorityTasks(
            @RequestParam(required = false)
            @Min(
                    value = 1,
                    message = "Идентификатор пользователя должен быть положительным"
            )
            Long userId,
            @RequestParam(defaultValue = "5")
            @Min(
                    value = 1,
                    message = "N должно быть больше 0"
            )
            int n,
            @RequestParam(defaultValue = "BST")
            TopNAlgorithm algorithm,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        var result = taskService.getTopNPriorityTasks(user.id(), userId, n, algorithm);
        var members = taskMemberService.findAllByTaskIds(
                result.result()
                        .stream()
                        .map(TaskDto::id)
                        .toList(),
                user.id()
        );
        return taskMapper.toListResponse(result, members, user.id());
    }

    @GetMapping("/{taskId}")
    public TaskDetailsResponse findById(
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            )
            Long taskId,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        return taskMapper.toDetailsResponse(
                taskService.findById(taskId, user.id()),
                taskMemberService.findAll(taskId, user.id())
        );
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TaskDetailsResponse create(
            @Valid
            @RequestBody
            CreateAdminTaskRequest request,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        var task = taskService.create(taskMapper.toCreateDto(request), request.ownerUserId());
        return taskMapper.toDetailsResponse(task, taskMemberService.findAll(task.id(), user.id()));
    }

    @PutMapping("/{taskId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            )
            Long taskId,
            @Valid
            @RequestBody
            UpdateTaskRequest request,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        taskService.update(taskId, taskMapper.toUpdateDto(request), user.id());
    }

    @DeleteMapping("/{taskId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            )
            Long taskId,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        taskService.delete(taskId, user.id());
    }
}
