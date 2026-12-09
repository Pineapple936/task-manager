package com.team.task_manager.repository.task.algorithm;

import static com.team.task_manager.jooq.generated.Tables.TASK_ALGORITHM_SETTINGS;

import com.team.task_manager.repository.task.algorithm.entity.TaskAlgorithmSettingsDto;
import com.team.task_manager.service.task.entity.sort.SortAlgorithm;
import com.team.task_manager.service.task.entity.sort.TopNAlgorithm;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class JooqTaskAlgorithmSettingsRepository implements TaskAlgorithmSettingsRepository {
    private static final short SETTINGS_ID = 1;
    private final DSLContext dsl;

    @Override
    public TaskAlgorithmSettingsDto find() {
        return dsl.selectFrom(TASK_ALGORITHM_SETTINGS)
                .where(TASK_ALGORITHM_SETTINGS.ID.eq(SETTINGS_ID))
                .fetchSingle(JooqTaskAlgorithmSettingsRepository::toDto);
    }

    @Override
    public void update(
            TaskAlgorithmSettingsDto settings
    ) {
        int updated = dsl.update(TASK_ALGORITHM_SETTINGS)
                .set(
                        TASK_ALGORITHM_SETTINGS.SORT_ALGORITHM, settings.sortAlgorithm()
                                .name()
                )
                .set(
                        TASK_ALGORITHM_SETTINGS.TOP_N_ALGORITHM, settings.topNAlgorithm()
                                .name()
                )
                .where(TASK_ALGORITHM_SETTINGS.ID.eq(SETTINGS_ID))
                .execute();
        if (updated != 1) {
            throw new IllegalStateException("Настройки алгоритмов задач отсутствуют");
        }
    }

    private static TaskAlgorithmSettingsDto toDto(
            Record record
    ) {
        return new TaskAlgorithmSettingsDto(
                SortAlgorithm.valueOf(record.get(TASK_ALGORITHM_SETTINGS.SORT_ALGORITHM)),
                TopNAlgorithm.valueOf(record.get(TASK_ALGORITHM_SETTINGS.TOP_N_ALGORITHM))
        );
    }
}
