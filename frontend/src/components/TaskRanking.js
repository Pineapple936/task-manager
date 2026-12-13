import { TaskDescription, TaskLinkDisclosure } from './TaskDetails';
import { DurationLabel } from './TaskStatus';

/** Выводит название и срок в карточке ранжированного списка. */
export function RankingTaskHeading({ task }) { // Объявляет компонент `RankingTaskHeading`; параметры в скобках передают ей исходные данные и обработчики.
  return (
    <div className="task-title-deadline ranking-title-deadline">
      <div className="ranking-name-toggle">
        <h2 className="task-name">{task.name}</h2>
      </div>
      <small className="task-deadline">
        {task.deadline
          ? 'Срок: ' +
            new Date(task.deadline).toLocaleString('ru-RU', {
              year: 'numeric',
              month: '2-digit',
              day: '2-digit',
              hour: '2-digit',
              minute: '2-digit',
            })
          : 'Без срока'}
      </small>
    </div>
  );
}

/** Отображает упорядоченные карточки рекомендаций или Top-N. */
export function TaskRanking({ // Делает указанное значение доступным для импорта в других модулях.
  tasks,
  allTasks,
  showLinks = true,
  showOwner = false,
  dataRevision,
}) {
  if (!tasks.length) return <p className="insight-empty">Задач пока нет.</p>;
  return (
    <ol className="ranking-list" role="list">
      {tasks.map((task, index) => (
        <li key={task.id}>
          <span className="ranking-position" aria-hidden="true">
            {index + 1}
          </span>
          <div className="ranking-task">
            {showLinks ? (
              <TaskLinkDisclosure task={task} allTasks={allTasks}>
                <RankingTaskHeading task={task} />
              </TaskLinkDisclosure>
            ) : (
              <RankingTaskHeading task={task} />
            )}
            <div className="row">
              <span className="task-role">Приоритет {task.priority}</span>
              <DurationLabel task={task} />
              {showOwner && <small>Владелец: {task.owner?.username || '—'}</small>}
            </div>
            <TaskDescription taskId={task.id} revision={dataRevision} />
          </div>
        </li>
      ))}
    </ol>
  );
}
