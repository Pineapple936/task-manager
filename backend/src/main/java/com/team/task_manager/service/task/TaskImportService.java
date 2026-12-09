package com.team.task_manager.service.task;

import com.team.task_manager.controller.error.exception.task.TaskImportException;
import com.team.task_manager.controller.error.exception.user.UserNotFoundException;
import com.team.task_manager.service.task.importer.ImportedTask;
import com.team.task_manager.service.task.importer.TaskImporter;
import com.team.task_manager.service.task.importer.TaskImportType;
import com.team.task_manager.service.user.UserService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class TaskImportService {
    private final Map<TaskImportType, TaskImporter> importers;
    private final TaskImportValidator validator;
    private final TaskService taskService;
    private final UserService userService;

    public TaskImportService(
            List<TaskImporter> importers, TaskImportValidator validator, TaskService taskService,
            UserService userService
    ) {
        this.importers = new HashMap<>();
        for (TaskImporter importer : importers) {
            if (this.importers.putIfAbsent(importer.type(), importer) != null) {
                throw new IllegalStateException("Повторный импортер для типа: " + importer.type());
            }
        }
        this.validator = validator;
        this.taskService = taskService;
        this.userService = userService;
    }

    public void importTasks(
            MultipartFile file,
            Long userId
    ) {
        List<ImportedTask> tasks = read(file, false);
        validator.validate(tasks);
        taskService.createAll(
                tasks.stream()
                        .map(ImportedTask::toDto)
                        .toList(),
                userId
        );
    }

    @Transactional
    public void importTasksForUsers(
            MultipartFile file
    ) {
        List<ImportedTask> tasks = read(file, true);
        validator.validateForAdmin(tasks);
        Map<Long, List<ImportedTask>> tasksByOwner = new LinkedHashMap<>();
        for (ImportedTask task : tasks) {
            tasksByOwner.computeIfAbsent(task.ownerUserId(), id -> new ArrayList<>())
                    .add(task);
        }
        List<String> errors = new ArrayList<>();
        for (var entry : tasksByOwner.entrySet()) {
            try {
                userService.findById(entry.getKey());
            } catch (UserNotFoundException exception) {
                for (ImportedTask task : entry.getValue()) {
                    errors.add(
                            task.source() + ": ownerUserId: пользователь " + entry.getKey()
                                    + " не найден"
                    );
                }
            }
        }
        if (!errors.isEmpty()) {
            throw new TaskImportException(String.join("\n", errors));
        }
        for (var entry : tasksByOwner.entrySet()) {
            taskService.createAll(
                    entry.getValue()
                            .stream()
                            .map(ImportedTask::toDto)
                            .toList(),
                    entry.getKey()
            );
        }
    }

    private List<ImportedTask> read(
            MultipartFile file,
            boolean forAdmin
    ) {
        TaskImporter importer = findImporter(file.getOriginalFilename());
        try {
            byte[] content = file.getBytes();
            String text = new String(
                    content,
                    StandardCharsets.UTF_8
            );
            int offset = text.startsWith("\uFEFF") ? 3 : 0; // Невидимая служебная отметка кодировки
            if ((offset == 0 ? text : text.substring(1)).isBlank()) {
                throw new TaskImportException("Файл не должен быть пустым");
            }
            List<ImportedTask> records;
            try (var input = new ByteArrayInputStream(
                    content,
                    offset,
                    content.length - offset
            )) {
                records = forAdmin ? importer.readForAdmin(input) : importer.read(input);
            }
            if (records.isEmpty()) {
                throw new TaskImportException("Файл должен содержать хотя бы одну задачу");
            }
            return records;
        } catch (IOException exception) {
            throw new TaskImportException("Не удалось прочитать файл");
        }
    }

    private TaskImporter findImporter(
            String filename
    ) {
        if (filename == null || filename.lastIndexOf('.') < 0) {
            throw new TaskImportException("Неподдерживаемый тип файла");
        }
        TaskImportType type;
        try {
            String extension = filename.substring(filename.lastIndexOf('.') + 1);
            type = TaskImportType.valueOf(extension.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new TaskImportException("Неподдерживаемый тип файла");
        }
        TaskImporter importer = importers.get(type);
        if (importer == null) {
            throw new IllegalStateException("Не зарегистрирован импортер для типа: " + type);
        }
        return importer;
    }
}
