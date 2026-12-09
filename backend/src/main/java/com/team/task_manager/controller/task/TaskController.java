package com.team.task_manager.controller.task;

import com.team.task_manager.controller.entity.response.AlgorithmResponse;
import com.team.task_manager.controller.task.entity.TaskMapper;
import com.team.task_manager.controller.task.entity.request.AddTaskMemberRequest;
import com.team.task_manager.controller.task.entity.request.CreateTaskRequest;
import com.team.task_manager.controller.task.entity.request.TaskListRequest;
import com.team.task_manager.controller.task.entity.request.UpdateTaskMemberRoleRequest;
import com.team.task_manager.controller.task.entity.request.UpdateTaskRequest;
import com.team.task_manager.controller.task.entity.response.TaskDetailsResponse;
import com.team.task_manager.controller.task.entity.response.TaskListItemResponse;
import com.team.task_manager.controller.task.entity.response.TaskMemberResponse;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.service.security.entity.AuthenticatedUser;
import com.team.task_manager.service.task.TaskMemberService;
import com.team.task_manager.service.task.TaskService;
import com.team.task_manager.service.task.TaskImportService;
import com.team.task_manager.service.task.entity.sort.TopNAlgorithm;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/tasks")
@RequiredArgsConstructor
@Validated
public class TaskController {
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
            MultipartFile file,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        taskImportService.importTasks(file, user.id());
    }

    @GetMapping
    public AlgorithmResponse<List<TaskListItemResponse>> findAll(
            @AuthenticationPrincipal
            AuthenticatedUser user,
            @Valid
            @ModelAttribute
            TaskListRequest request
    ) {
        var result = taskService.findAll(
                user.id(), taskMapper.toFilterCriteria(request), request.sortBy(),
                request.direction()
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
            CreateTaskRequest request,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        var createdTask = taskService.create(taskMapper.toCreateDto(request), user.id());
        return taskMapper.toDetailsResponse(
                createdTask, taskMemberService.findAll(createdTask.id(), user.id())
        );
    }

    @GetMapping("/{taskId}/members")
    public List<TaskMemberResponse> findMembers(
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            )
            Long taskId,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        return taskMemberService.findAll(taskId, user.id())
                .stream()
                .map(taskMapper::toMemberResponse)
                .toList();
    }

    @PostMapping("/{taskId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    public void addMember(
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            )
            Long taskId,
            @Valid
            @RequestBody
            AddTaskMemberRequest request,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        taskMemberService.add(
                taskId, request.userId(), taskMapper.toDatabaseRole(request.role()), user.id()
        );
    }

    @PatchMapping("/{taskId}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateMemberRole(
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            )
            Long taskId,
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор пользователя должен быть положительным"
            )
            Long userId,
            @Valid
            @RequestBody
            UpdateTaskMemberRoleRequest request,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        taskMemberService
                .updateRole(taskId, userId, taskMapper.toDatabaseRole(request.role()), user.id());
    }

    @DeleteMapping("/{taskId}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMember(
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            )
            Long taskId,
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор пользователя должен быть положительным"
            )
            Long userId,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        taskMemberService.delete(taskId, userId, user.id());
    }

    @PostMapping("/{taskId}/dependencies/{dependencyTaskId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addDependency(
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            )
            Long taskId,
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            )
            Long dependencyTaskId,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        taskService.addDependency(taskId, dependencyTaskId, user.id());
    }

    @DeleteMapping("/{taskId}/dependencies/{dependencyTaskId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDependency(
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            )
            Long taskId,
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            )
            Long dependencyTaskId,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        taskService.deleteDependency(taskId, dependencyTaskId, user.id());
    }

    @PostMapping("/{taskId}/tags/{tagId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addTag(
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            )
            Long taskId,
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор тега должен быть положительным"
            )
            Long tagId,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        taskService.addTag(taskId, tagId, user.id());
    }

    @DeleteMapping("/{taskId}/tags/{tagId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTag(
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            )
            Long taskId,
            @PathVariable
            @Min(
                    value = 1,
                    message = "Идентификатор тега должен быть положительным"
            )
            Long tagId,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        taskService.deleteTag(taskId, tagId, user.id());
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

    @GetMapping("/top-priority")
    public AlgorithmResponse<List<TaskListItemResponse>> getTopNPriorityTasks(
            @AuthenticationPrincipal
            AuthenticatedUser user,
            @RequestParam(defaultValue = "5")
            @Min(
                    value = 1,
                    message = "N должно быть больше 0"
            )
            int n
    ) {
        var result = taskService.getTopNPriorityTasks(user.id(), n, TopNAlgorithm.BST);
        var members = taskMemberService.findAllByTaskIds(
                result.result()
                        .stream()
                        .map(TaskDto::id)
                        .toList(),
                user.id()
        );
        return taskMapper.toListResponse(result, members, user.id());
    }

    @GetMapping("/recommended")
    public AlgorithmResponse<List<TaskListItemResponse>> getRecommended(
            @RequestParam(required = false)
            List<@Min(
                    value = 1,
                    message = "Идентификатор задачи должен быть положительным"
            ) Long> taskIds,
            @AuthenticationPrincipal
            AuthenticatedUser user
    ) {
        var result = taskService.getRecommendedOrder(user.id(), taskIds);
        var members = taskMemberService.findAllByTaskIds(
                result.result()
                        .stream()
                        .map(TaskDto::id)
                        .toList(),
                user.id()
        );
        return taskMapper.toListResponse(result, members, user.id());
    }

    @GetMapping("/search")
    public AlgorithmResponse<List<TaskListItemResponse>> searchTasks(
            @AuthenticationPrincipal
            AuthenticatedUser user,
            @RequestParam("name")
            @NotBlank
            @Size(
                    max = 255,
                    message = "Поисковый запрос должен содержать не больше 255 символов"
            )
            @Pattern(
                    regexp = "[^\\x00]*",
                    message = "Текст не должен содержать нулевой символ"
            )
            String query
    ) {
        var result = taskService.searchTasks(user.id(), query);
        var members = taskMemberService.findAllByTaskIds(
                result.result()
                        .stream()
                        .map(TaskDto::id)
                        .toList(),
                user.id()
        );
        return taskMapper.toListResponse(result, members, user.id());
    }
}
