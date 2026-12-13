/** Преобразует серверный срок в локальные дату и время формы. */
export function localDateTime(value) { // Объявляет функцию `localDateTime`; параметры в скобках передают ей исходные данные и обработчики.
  if (!value) return '';
  const date = new Date(value);
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
}

/** Преобразует границу календарного дня в ISO-строку. */
export function deadlineBoundary(day, endOfDay) { // Объявляет функцию `deadlineBoundary`; параметры в скобках передают ей исходные данные и обработчики.
  return new Date(day + (endOfDay ? 'T23:59:59.999' : 'T00:00:00')).toISOString();
}

/** Поля сортировки, поддерживаемые сервером. */
export const serverSortFields = new Set(['PRIORITY', 'DEADLINE', 'NAME']); // Инициализирует переменную `serverSortFields`: создаёт коллекцию для быстрого поиска и контроля уникальности.

/** Правила сравнения русскоязычных названий и чисел. */
export const collator = new Intl.Collator('ru', { numeric: true, sensitivity: 'base' });

/** Сортирует задачи по дате создания или тегам на клиенте. */
export function sortClientTasks(tasks, field, direction) { // Объявляет функцию `sortClientTasks`; параметры в скобках передают ей исходные данные и обработчики.
  if (!['CREATED_AT', 'TAGS'].includes(field)) return tasks; // Проверяет условие `!['CREATED_AT', 'TAGS'].includesfield` и при его выполнении сразу завершает текущую операцию или компонент.
  // Вычисляем ключи один раз; отсутствующие значения всегда оставляем в конце.
  const value = (task) => {
    if (field === 'CREATED_AT') {
      const timestamp = task.createdAt ? Date.parse(task.createdAt) : NaN;
      return Number.isFinite(timestamp) ? timestamp : null;
    }
    const names = (task.tags || [])
      .map((tag) => tag.name)
      .filter((name) => typeof name === 'string' && name.trim())
      .sort(collator.compare);
    return names.length ? names : null;
  };
  const compareTags = (a, b) => { // Инициализирует переменную `compareTags`: задаёт функцию обратного вызова для дальнейшего выполнения.
    for (let i = 0; i < Math.min(a.length, b.length); i++) {
      const diff = collator.compare(a[i], b[i]);
      if (diff) return diff;
    }
    return a.length - b.length;
  };
  return tasks
    .map((task, index) => ({ task, index, key: value(task) }))
    .sort((a, b) => {
      if (a.key === null || b.key === null) {
        if (a.key === b.key) return a.index - b.index;
        return a.key === null ? 1 : -1;
      }
      const diff = field === 'CREATED_AT' ? a.key - b.key : compareTags(a.key, b.key);
      return (direction === 'DESC' ? -diff : diff) || a.index - b.index;
    })
    .map((item) => item.task);
}

// Компоненты интерфейса.
/** Отображаемые названия статусов задач. */
export const statuses = { planned: 'Запланирована', started: 'В работе', completed: 'Выполнена' };

/** Подписи алгоритмов для интерфейса администратора. */
export const algorithms = {
  BST: 'Дерево поиска (BST)',
  QUICK: 'Быстрая сортировка',
  MERGE: 'Слиянием',
  INSERTION: 'Вставками',
};

/** Отображаемые роли участников задачи. */
export const roleLabels = { owner: 'Владелец', editor: 'Редактор', viewer: 'Читатель' };

/** Единое сообщение о неверных учётных данных. */
export const invalidCredentialsMessage = 'Неверный логин или пароль';

/** Формат вывода измерений в миллисекундах. */
export const milliseconds = new Intl.NumberFormat('ru-RU', { maximumFractionDigits: 6 });

/** Преобразует оценку в минутах в часы и минуты. */
export function formatDuration(minutes) { // Объявляет функцию `formatDuration`; параметры в скобках передают ей исходные данные и обработчики.
  if (!Number.isInteger(minutes) || minutes <= 0) return '';
  const h = Math.floor(minutes / 60),
    m = minutes % 60;
  return [h ? h + ' ч' : '', m ? m + ' мин' : ''].filter(Boolean).join(' ');
}

// Владелец системного тега отсутствует по серверному контракту.
/** Определяет системный тег по отсутствию владельца. */
export function isSystemTag(tag) { // Объявляет функцию `isSystemTag`; параметры в скобках передают ей исходные данные и обработчики.
  return tag.ownerUserId === null;
}

/** Проверяет принадлежность тега текущему пользователю. */
export function canManageTag(tag, user) { // Объявляет функцию `canManageTag`; параметры в скобках передают ей исходные данные и обработчики.
  return tag.ownerUserId === user.id;
}
