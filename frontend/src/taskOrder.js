export const serverSortFields = new Set(['PRIORITY', 'DEADLINE', 'NAME']); // Инициализирует переменную `serverSortFields`: создаёт коллекцию для быстрого поиска и контроля уникальности.
const collator = new Intl.Collator('ru', { numeric: true, sensitivity: 'base' });
export function sortClientTasks(tasks, field, direction) { // Объявляет функцию `sortClientTasks`; параметры в скобках передают ей исходные данные и обработчики.
  if (!['CREATED_AT', 'TAGS'].includes(field)) return tasks; // Проверяет условие `!['CREATED_AT', 'TAGS'].includesfield` и при его выполнении сразу завершает текущую операцию или компонент.
  const value = (task) =>
    field === 'CREATED_AT'
      ? task.createdAt
        ? Date.parse(task.createdAt)
        : null
      : task.tags?.length
        ? task.tags
            .map((tag) => tag.name)
            .sort(collator.compare)
            .join(', ')
        : null;
  return [...tasks].sort((a, b) => {
    const av = value(a),
      bv = value(b);
    if (av == null || Number.isNaN(av)) return bv == null || Number.isNaN(bv) ? 0 : 1;
    if (bv == null || Number.isNaN(bv)) return -1;
    const diff = field === 'CREATED_AT' ? av - bv : collator.compare(av, bv);
    return direction === 'DESC' ? -diff : diff;
  });
}
