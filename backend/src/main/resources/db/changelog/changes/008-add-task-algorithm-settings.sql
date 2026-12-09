--liquibase formatted sql

--changeset task-manager:008-add-task-algorithm-settings
CREATE TABLE task_algorithm_settings (
  id SMALLINT PRIMARY KEY DEFAULT 1,
  sort_algorithm VARCHAR(16) NOT NULL,
  top_n_algorithm VARCHAR(16) NOT NULL,
  CONSTRAINT chk_task_algorithm_settings_singleton CHECK (id = 1),
  CONSTRAINT chk_task_sort_algorithm CHECK (sort_algorithm IN ('QUICK', 'MERGE', 'INSERTION')),
  CONSTRAINT chk_task_top_n_algorithm CHECK (top_n_algorithm IN ('BST', 'QUICK', 'MERGE', 'INSERTION'))
);

INSERT INTO task_algorithm_settings (sort_algorithm, top_n_algorithm)
VALUES ('MERGE', 'BST');

--rollback DROP TABLE task_algorithm_settings;
