package com.team.task_manager.service.task.importer;

import com.team.task_manager.controller.error.exception.task.TaskImportException;
import java.io.InputStream;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
public class JsonTaskImporter implements TaskImporter {
    private final ObjectMapper objectMapper;

    @Override
    public TaskImportType type() {
        return TaskImportType.JSON;
    }

    @Override
    public List<ImportedTask> read(
            InputStream input
    ) {
        try {
            ImportedTask[] tasks = objectMapper.readerFor(ImportedTask[].class)
                    // Запрещаем лишние данные после массива задач
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    // Запрещаем преобразовывать дробные числа в целые
                    .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                    .readValue(input);
            if (tasks == null) {
                throw new TaskImportException("JSON должен содержать массив задач");
            }
            List<ImportedTask> records = new ArrayList<>();
            for (int index = 0; index < tasks.length; index++) {
                ImportedTask task = tasks[index];
                String source = "JSON[" + index + "]";
                if (task == null) {
                    records.add(
                            new ImportedTask(
                                    source,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null
                            )
                    );
                    continue;
                }
                String deadline = task.deadline() == null
                        ? null
                        : DateTimeFormatter.ISO_OFFSET_DATE_TIME
                                .format(OffsetDateTime.parse(task.deadline()));
                records.add(
                        new ImportedTask(
                                source,
                                task.name(),
                                task.description(),
                                task.priority(),
                                deadline,
                                task.estimatedDurationMinutes(),
                                task.ownerUserId(),
                                task.taskKey(),
                                task.dependencyKeys()
                        )
                );
            }
            return records;
        } catch (JacksonException | DateTimeParseException exception) {
            throw new TaskImportException(
                    "Некорректный JSON: проверьте структуру и содержимое файла"
            );
        }
    }

}
