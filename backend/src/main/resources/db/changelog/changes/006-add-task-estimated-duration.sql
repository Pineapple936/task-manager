--liquibase formatted sql

--changeset task-manager:006-add-task-estimated-duration
ALTER TABLE tasks
  ADD COLUMN estimated_duration_minutes INTEGER,
  ADD CONSTRAINT chk_tasks_estimated_duration_positive
    CHECK (estimated_duration_minutes IS NULL OR estimated_duration_minutes > 0);

--rollback ALTER TABLE tasks DROP CONSTRAINT chk_tasks_estimated_duration_positive;
--rollback ALTER TABLE tasks DROP COLUMN estimated_duration_minutes;
