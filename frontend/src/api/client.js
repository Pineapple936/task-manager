// Серверные запросы, маршруты и вспомогательные функции задач.
// Запросы идут через локальный прокси. Cookie позволяет серверу узнать пользователя.
/** Отправляет HTTP-запрос через прокси, обрабатывает JSON и ошибки сессии. */
export async function api(path, method = 'GET', data, signal) { // Объявляет функцию `api`; параметры в скобках передают ей исходные данные и обработчики.
  const isFile = data instanceof FormData;
  let response;
  try { // Начинает участок, ошибки которого обрабатываются в блоке catch.
    response = await fetch('/api' + path, {
      method,
      signal,
      credentials: 'same-origin',
      headers: {
        Accept: 'application/json',
        ...(data && !isFile ? { 'Content-Type': 'application/json' } : {}),
      },
      body: isFile ? data : JSON.stringify(data), // Заполняет поле `body` телом HTTP-запроса; это значение будет передано дальше в объекте.
    });
  } catch (err) {
    if (err.name === 'AbortError') throw err; // Проверяет условие `err.name === 'AbortError'`; следующий блок выполняется, только если результат проверки истинный.
    throw new Error('Нет соединения с сервером. Проверь запуск бэкенда.'); // Прерывает текущую операцию и передаёт вызывающему коду описанную ошибку.
  }
  const raw = await response.text();
  const json = response.headers.get('content-type')?.includes('application/json');
  let result = null;
  if (raw && json) {
    try { // Начинает участок, ошибки которого обрабатываются в блоке catch.
      result = JSON.parse(raw); // Обновляет или задаёт `result`; правая часть определяет новое значение.
    } catch {
      const error = new Error('Сервер вернул некорректный ответ.');
      error.status = response.status;
      throw error; // Прерывает текущую операцию и передаёт вызывающему коду описанную ошибку.
    }
  }
  if (!response.ok || (raw && !json)) {
    const fields = Object.values(result?.fieldErrors || {}).join(' ');
    const error = new Error(
      fields || result?.message || 'Проверь, запущен ли сервер на порту 8080.'
    );
    error.status = response.status;
    error.code = result?.error;
    if (response.status === 401 && !path.startsWith('/auth/'))
      window.dispatchEvent(new Event('session-expired'));
    throw error; // Прерывает текущую операцию и передаёт вызывающему коду описанную ошибку.
  }
  return result;
}

/** Нормализует список и раздельно измеряет длительность HTTP-запроса. */
export async function fetchTaskList(path, signal) { // Объявляет функцию `fetchTaskList`; параметры в скобках передают ей исходные данные и обработчики.
  const started = performance.now();
  const response = await api(path, 'GET', undefined, signal);
  const requestTimeMs = performance.now() - started;
  if (Array.isArray(response)) return { tasks: response, executionTimeMs: null, requestTimeMs }; // Проверяет условие `Array.isArrayresponse` и при его выполнении сразу завершает текущую операцию или компонент.
  if (!Array.isArray(response?.result)) {
    throw new Error('Сервер вернул список задач в неожиданном формате.'); // Прерывает текущую операцию и передаёт вызывающему коду описанную ошибку.
  }
  return { tasks: response.result, executionTimeMs: response.executionTimeMs, requestTimeMs };
}

// PUT задачи требует полный объект, включая поля, которые пользователь не менял.
/** Формирует полный объект для PUT, сохраняя неизменённые поля. */
export function taskUpdatePayload(current, changes = {}) { // Объявляет функцию `taskUpdatePayload`; параметры в скобках передают ей исходные данные и обработчики.
  const task = { ...current, ...changes };
  return {
    name: task.name,
    description: task.description ?? null,
    priority: task.priority,
    status: task.status,
    deadline: task.deadline ?? null,
    estimatedDurationMinutes: task.estimatedDurationMinutes ?? null,
  };
}

/** Читает актуальное состояние задачи и отправляет полное обновление. */
export async function updateTask(id, changes, base = '/tasks') { // Объявляет функцию `updateTask`; параметры в скобках передают ей исходные данные и обработчики.
  const current = await api(base + '/' + id);
  await api(base + '/' + id, 'PUT', taskUpdatePayload(current, changes));
}
