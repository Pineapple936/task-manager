/** Адреса страниц личного рабочего пространства. */
export const workspacePaths = {
  tasks: '/tasks',
  plan: '/recommended',
  top: '/top-priority',
  stats: '/statistics',
  tags: '/tags',
};

/** Адреса административных страниц. */
export const adminPaths = {
  admin: '/admin',
  adminUsers: '/admin/users',
  adminTasks: '/admin/tasks',
  adminTags: '/admin/tags',
  adminStats: '/admin/statistics',
  adminAlgorithms: '/admin/algorithms',
};

/** Подписи разделов административной навигации. */
export const adminTitles = {
  admin: 'Обзор',
  adminUsers: 'Пользователи',
  adminTasks: 'Все задачи',
  adminTags: 'Все теги',
  adminStats: 'Общая статистика',
  adminAlgorithms: 'Алгоритмы',
};

/** Определяет административный раздел по адресу браузера. */
export function adminPageKey(path) { // Объявляет функцию `adminPageKey`; параметры в скобках передают ей исходные данные и обработчики.
  return (
    Object.keys(adminPaths).find((key) => adminPaths[key] === path) ||
    (/^\/admin\/tasks\/[1-9]\d*$/.test(path) ? 'adminTasks' : null)
  );
}

/** Нормализует адрес и ограничивает маршруты с учётом сессии и роли. */
export function resolvePage(path, user) { // Объявляет функцию `resolvePage`; параметры в скобках передают ей исходные данные и обработчики.
  if (user) {
    if (path.startsWith('/app/')) path = path.slice(4);
    if (adminPageKey(path)) return user.role === 'ADMIN' ? path : workspacePaths.tasks; // Проверяет условие `adminPageKeypath` и при его выполнении сразу завершает текущую операцию или компонент.
    return Object.values(workspacePaths).includes(path) || /^\/tasks\/[1-9]\d*$/.test(path)
      ? path
      : workspacePaths.tasks;
  }
  return path === '/register' ? path : '/login';
}

/** Формирует адрес списка задач с параметрами сортировки. */
export function taskListPath(params, adminUserId, algorithm) { // Объявляет функцию `taskListPath`; параметры в скобках передают ей исходные данные и обработчики.
  if (algorithm && adminUserId != null) { // Проверяет условие `algorithm && adminUserId != null`; следующий блок выполняется, только если результат проверки истинный.
    const adminParams = new URLSearchParams(params); // Инициализирует переменную `adminParams`: собирает параметры URL с корректным кодированием значений.
    adminParams.append('userIds', String(adminUserId));
    adminParams.set('algorithm', algorithm);
    return '/admin/tasks?' + adminParams;
  }
  return '/tasks?' + params;
}

/** Формирует запрос N наиболее приоритетных задач. */
export function topPriorityPath(n, adminUserId, algorithm) { // Объявляет функцию `topPriorityPath`; параметры в скобках передают ей исходные данные и обработчики.
  const params = new URLSearchParams({ n }); // Инициализирует переменную `params`: собирает параметры URL с корректным кодированием значений.
  if (adminUserId != null) { // Проверяет условие `adminUserId != null`; следующий блок выполняется, только если результат проверки истинный.
    params.set('userId', adminUserId);
    params.set('algorithm', algorithm);
    return '/admin/tasks/top-priority?' + params;
  }
  return '/tasks/top-priority?' + params;
}

/** Формирует запрос рекомендаций для всех или выбранных задач. */
export function recommendedPath(ids = null) { // Объявляет функцию `recommendedPath`; параметры в скобках передают ей исходные данные и обработчики.
  if (ids === null) return '/tasks/recommended';
  const unique = [...new Set(ids)]; // Инициализирует переменную `unique`: создаёт коллекцию для быстрого поиска и контроля уникальности.
  if (!unique.length || unique.some((id) => !Number.isSafeInteger(id) || id < 1))
    throw new Error('Выберите хотя бы одну доступную задачу.'); // Прерывает текущую операцию и передаёт вызывающему коду описанную ошибку.
  return '/tasks/recommended?' + new URLSearchParams({ taskIds: unique.join(',') }); // Передаёт результат текущей функции вызывающему коду; значение может быть строкой, объектом, callback или JSX.
}
