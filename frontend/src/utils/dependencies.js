import { api } from '../api/client';

// Планирование зависимостей без записи на сервер: проверяем весь доступный граф.
/** Проверяет план добавления и удаления рёбер без записи на сервер. */
export function planDependencyChanges(tasks, additions, removals = []) { // Объявляет функцию `planDependencyChanges`; параметры в скобках передают ей исходные данные и обработчики.
  const graph = new Map( // Инициализирует переменную `graph`: создаёт коллекцию для быстрого поиска и контроля уникальности.
    tasks.map((task) => [task.id, new Set((task.dependencies || []).map((dep) => dep.id))]) // Преобразует каждую запись коллекции в новую запись или элемент интерфейса.
  );
  const deleted = [];
  for (const edge of removals) {
    if (graph.get(edge.taskId)?.delete(edge.dependencyId)) deleted.push(edge); // Проверяет условие `graph.getedge.taskId?.deleteedge.dependencyId`; следующий блок выполняется, только если результат проверки истинный.
  }
  // Ищет путь от вершины к цели для предварительной проверки цикла.
  function reaches(from, target) { // Объявляет функцию `reaches`; параметры в скобках передают ей исходные данные и обработчики.
    const seen = new Set(), // Инициализирует переменную `seen`: создаёт коллекцию для быстрого поиска и контроля уникальности.
      pending = [from];
    while (pending.length) {
      const id = pending.pop();
      if (id === target) return true;
      if (seen.has(id)) continue;
      seen.add(id);
      pending.push(...(graph.get(id) || []));
    }
    return false;
  }
  const added = [];
  for (const edge of additions) {
    const { taskId, dependencyId } = edge;
    if (taskId === dependencyId) throw new Error('Задача не может зависеть от самой себя.'); // Проверяет условие `taskId === dependencyId`; следующий блок выполняется, только если результат проверки истинный.
    if (!graph.has(taskId)) throw new Error('Одна из выбранных задач больше недоступна.'); // Проверяет условие `!graph.hastaskId`; следующий блок выполняется, только если результат проверки истинный.
    if (graph.get(taskId).has(dependencyId)) continue; // Проверяет условие `graph.gettaskId.hasdependencyId`; следующий блок выполняется, только если результат проверки истинный.
    if (!graph.has(dependencyId)) throw new Error('Одна из выбранных задач больше недоступна.'); // Проверяет условие `!graph.hasdependencyId`; следующий блок выполняется, только если результат проверки истинный.
    if (reaches(dependencyId, taskId)) // Проверяет условие `reachesdependencyId, taskId`; следующий блок выполняется, только если результат проверки истинный.
      throw new Error('Выбранные связи образуют цикл зависимостей. Измените выбор.'); // Прерывает текущую операцию и передаёт вызывающему коду описанную ошибку.
    graph.get(taskId).add(dependencyId);
    added.push(edge);
  }
  return { additions: added, removals: deleted };
}

// Независимые предшественники/последователи не обязаны выполняться по очереди.
/** Строит только прямые рёбра между текущей задачей и выбранными задачами. */
export function relativeEdges(anchor, before, after) { // Объявляет функцию `relativeEdges`; параметры в скобках передают ей исходные данные и обработчики.
  return [
    ...before.map((dependencyId) => ({ taskId: anchor, dependencyId })),
    ...after.map((taskId) => ({ taskId, dependencyId: anchor })),
  ];
}

/** Определяет ранее сохранённые прямые связи, которые сняты пользователем. */
export function relativeRemovals(anchor, initialBefore, initialAfter, before, after) { // Объявляет функцию `relativeRemovals`; параметры в скобках передают ей исходные данные и обработчики.
  return [
    ...initialBefore
      .filter((id) => !before.includes(id))
      .map((dependencyId) => ({ taskId: anchor, dependencyId })),
    ...initialAfter
      .filter((id) => !after.includes(id))
      .map((taskId) => ({ taskId, dependencyId: anchor })),
  ];
}

/** Предварительно проверяет право изменять затронутые задачи. */
export async function checkDependencyPermissions(plan, user, newId = null) { // Объявляет функцию `checkDependencyPermissions`; параметры в скобках передают ей исходные данные и обработчики.
  if (user.role === 'ADMIN') return; // Проверяет условие `user.role === 'ADMIN'` и при его выполнении сразу завершает текущую операцию или компонент.
  const ids = [...new Set([...plan.additions, ...plan.removals].map((edge) => edge.taskId))].filter( // Инициализирует переменную `ids`: создаёт коллекцию для быстрого поиска и контроля уникальности.
    (id) => id !== newId
  );
  for (const id of ids) {
    const full = await api('/tasks/' + id);
    const role = full.members?.find((member) => member.userId === user.id)?.role;
    if (!['owner', 'editor'].includes(role)) // Проверяет условие `!['owner', 'editor'].includesrole`; следующий блок выполняется, только если результат проверки истинный.
      throw new Error('Нет прав менять связи задачи «' + full.name + '».'); // Прерывает текущую операцию и передаёт вызывающему коду описанную ошибку.
  }
}

/** Последовательно отправляет удаление и добавление зависимостей. */
export async function writeDependencyChanges(plan, anchor, actualId) { // Объявляет функцию `writeDependencyChanges`; параметры в скобках передают ей исходные данные и обработчики.
  const resolve = (id) => (id === anchor ? actualId : id); // Инициализирует переменную `resolve`: задаёт функцию обратного вызова для дальнейшего выполнения.
  let done = 0;
  try { // Начинает участок, ошибки которого обрабатываются в блоке catch.
    for (const [method, edges] of [
      ['DELETE', plan.removals],
      ['POST', plan.additions],
    ]) {
      for (const { taskId, dependencyId } of edges) { // Начинает последовательный обход коллекции или диапазона значений.
        await api('/tasks/' + resolve(taskId) + '/dependencies/' + resolve(dependencyId), method);
        done++;
      }
    }
  } catch (err) {
    throw new Error((done ? 'Уже сохранено изменений связей: ' + done + '. ' : '') + err.message); // Прерывает текущую операцию и передаёт вызывающему коду описанную ошибку.
  }
}

// Связи направленные: dependency выполняется перед task.
/** Возвращает уникальные прямые предшественники и последователи. */
export function directLinks(task, tasks) { // Объявляет функцию `directLinks`; параметры в скобках передают ей исходные данные и обработчики.
  const before = [...new Map((task.dependencies || []).map((dep) => [dep.id, dep])).values()]; // Инициализирует переменную `before`: создаёт коллекцию для быстрого поиска и контроля уникальности.
  const after = [
    ...new Map( // Копирует свойства указанного объекта в новый объект, сохраняя общие поля без повторного перечисления.
      tasks
        .filter(
          (item) =>
            item.id !== task.id && (item.dependencies || []).some((dep) => dep.id === task.id)
        )
        .map((item) => [item.id, item])
    ).values(),
  ];
  return { before, after };
}
