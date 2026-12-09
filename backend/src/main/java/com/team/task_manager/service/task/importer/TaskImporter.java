package com.team.task_manager.service.task.importer;

import java.io.InputStream;
import java.util.List;

public interface TaskImporter {
    TaskImportType type();

    List<ImportedTask> read(
            InputStream input
    );

    default List<ImportedTask> readForAdmin(
            InputStream input
    ) {
        return read(input);
    }
}
