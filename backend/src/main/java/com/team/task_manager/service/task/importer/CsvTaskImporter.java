package com.team.task_manager.service.task.importer;

import com.team.task_manager.controller.error.exception.task.TaskImportException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Component;

@Component
public class CsvTaskImporter implements TaskImporter {
    private static final List<String> HEADERS = List
            .of("name", "description", "priority", "deadline", "estimatedDurationMinutes");
    private static final List<String> ADMIN_HEADERS = List.of(
            "ownerUserId", "name", "description", "priority", "deadline", "estimatedDurationMinutes"
    );

    @Override
    public TaskImportType type() {
        return TaskImportType.CSV;
    }

    @Override
    public List<ImportedTask> read(
            InputStream input
    ) {
        return read(input, HEADERS);
    }

    @Override
    public List<ImportedTask> readForAdmin(
            InputStream input
    ) {
        return read(input, ADMIN_HEADERS);
    }

    private List<ImportedTask> read(
            InputStream input,
            List<String> expectedHeaders
    ) {
        CSVFormat format = CSVFormat.RFC4180.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .get();
        List<ImportedTask> tasks = new ArrayList<>();
        long line = 1;
        try (var parser = format.parse(
                new InputStreamReader(
                        input,
                        StandardCharsets.UTF_8
                )
        )) {
            List<String> headers = parser.getHeaderNames();
            boolean validHeaders = headers.containsAll(expectedHeaders)
                    && (headers.size() == expectedHeaders.size()
                            || headers.size() == expectedHeaders.size() + 2
                                    && headers.containsAll(List.of("taskKey", "dependencyKeys")));
            if (!validHeaders) {
                throw new TaskImportException(
                        "CSV должен содержать заголовки " + String.join(",", expectedHeaders)
                                + "; для импорта связей добавьте taskKey и dependencyKeys"
                );
            }
            var records = parser.iterator();
            while (true) {
                line = parser.getCurrentLineNumber() + 1;
                if (!records.hasNext()) {
                    break;
                }
                CSVRecord record = records.next();
                if (!record.isConsistent()) {
                    throw new TaskImportException(
                            "CSV, строка " + line + ": количество полей не совпадает с заголовками"
                    );
                }
                tasks.add(toImportedTask(record, line));
            }
        } catch (NumberFormatException exception) {
            throw new TaskImportException(
                    "CSV, строка " + line + ": priority: приоритет должен быть целым числом"
            );
        } catch (DateTimeParseException exception) {
            throw new TaskImportException(
                    "CSV, строка " + line
                            + ": deadline: дедлайн должен быть датой ISO 8601 с часовым поясом"
            );
        } catch (IOException | UncheckedIOException | IllegalArgumentException exception) {
            throw new TaskImportException(
                    "CSV, строка " + line + ": проверьте заголовки, кавычки и разделители"
            );
        }
        return tasks;
    }

    private ImportedTask toImportedTask(
            CSVRecord record,
            long line
    ) {
        String priority = record.get("priority");
        String deadline = record.get("deadline");
        String duration = record.get("estimatedDurationMinutes");
        Long ownerUserId = null;
        if (record.isMapped("ownerUserId")) {
            String owner = record.get("ownerUserId");
            try {
                ownerUserId = owner.isEmpty() ? null : Long.valueOf(owner);
            } catch (NumberFormatException exception) {
                throw new TaskImportException(
                        "CSV, строка " + line
                                + ": ownerUserId: идентификатор должен быть целым числом"
                );
            }
        }
        Integer estimatedDurationMinutes;
        try {
            estimatedDurationMinutes = duration.isEmpty() ? null : Integer.valueOf(duration);
        } catch (NumberFormatException exception) {
            throw new TaskImportException(
                    "CSV, строка " + line + ": estimatedDurationMinutes: "
                            + "длительность должна быть целым числом минут"
            );
        }
        return new ImportedTask(
                "CSV, строка " + line,
                record.get("name"),
                record.get("description"),
                priority.isEmpty() ? null : Integer.valueOf(priority),
                deadline.isEmpty()
                        ? null
                        : DateTimeFormatter.ISO_OFFSET_DATE_TIME
                                .format(OffsetDateTime.parse(deadline)),
                estimatedDurationMinutes,
                ownerUserId,
                record.isMapped("taskKey") && !record.get("taskKey")
                        .isEmpty() ? record.get("taskKey") : null,
                record.isMapped("dependencyKeys") && !record.get("dependencyKeys")
                        .isEmpty()
                                ? Arrays.asList(
                                        record.get("dependencyKeys")
                                                .split(";", -1)
                                )
                                : List.of()
        );
    }
}
