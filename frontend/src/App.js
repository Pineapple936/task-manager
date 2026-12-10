import { useCallback, useEffect, useRef, useState } from 'react';
import './App.css';

// Серверные запросы, маршруты и вспомогательные функции задач.
// Запросы идут через локальный прокси. Cookie позволяет серверу узнать пользователя.
async function api(path, method = 'GET', data, signal) {
  const isFile = data instanceof FormData;
  let response;
  try {
    response = await fetch(path, {
      method,
      signal,
      credentials: 'same-origin',
      headers: { Accept: 'application/json', ...(data && !isFile ? { 'Content-Type': 'application/json' } : {}) },
      body: isFile ? data : JSON.stringify(data),
    });
  } catch (err) {
    if (err.name === 'AbortError') throw err;
    throw new Error('Нет соединения с сервером. Проверь запуск бэкенда.');
  }
  const raw = await response.text();
  const json = response.headers.get('content-type')?.includes('application/json');
  const result = raw && json ? JSON.parse(raw) : null;
  if (!response.ok || (raw && !json)) {
    const fields = Object.values(result?.fieldErrors || {}).join(' ');
    const error = new Error(fields || result?.message || 'Проверь, запущен ли сервер на порту 8080.');
    error.status = response.status;
    error.code = result?.error;
    if (response.status === 401 && !path.startsWith('/auth/')) window.dispatchEvent(new Event('session-expired'));
    throw error;
  }
  return result;
}

async function fetchTaskList(path, signal) {
  const response = await api(path, 'GET', undefined, signal);
  if (Array.isArray(response)) return { tasks: response, executionTimeMs: null };
  if (!Array.isArray(response?.result)) {
    throw new Error('Сервер вернул список задач в неожиданном формате.');
  }
  return { tasks: response.result, executionTimeMs: response.executionTimeMs };
}

// PUT задачи требует полный объект, включая поля, которые пользователь не менял.
function taskUpdatePayload(current, changes = {}) {
  const task = {...current, ...changes};
  return {name:task.name, description:task.description ?? null, priority:task.priority,
    status:task.status, deadline:task.deadline ?? null, estimatedDurationMinutes:task.estimatedDurationMinutes ?? null};
}
async function updateTask(id, changes, base = '/tasks') {
  const current = await api(base + '/' + id);
  await api(base + '/' + id, 'PUT', taskUpdatePayload(current, changes));
}

const workspacePaths = {
  tasks: '/app/tasks',
  plan: '/app/recommended',
  top: '/app/top-priority',
  stats: '/app/statistics',
  tags: '/app/tags',
};

function resolvePage(path, signedIn) {
  if (signedIn) {
    return Object.values(workspacePaths).includes(path) || /^\/app\/tasks\/[1-9]\d*$/.test(path) ? path : workspacePaths.tasks;
  }
  return path === '/register' ? path : '/login';
}

function localDateTime(value) {
  if (!value) return '';
  const date = new Date(value);
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
}

function deadlineBoundary(day, endOfDay) {
  return new Date(day + (endOfDay ? 'T23:59:59.999' : 'T00:00:00')).toISOString();
}

function taskListPath(params, adminUserId, algorithm) {
  if (algorithm && adminUserId != null) {
    const adminParams = new URLSearchParams(params);
    adminParams.set('userId', adminUserId);
    adminParams.set('algorithm', algorithm);
    return '/admin/tasks?' + adminParams;
  }
  return '/tasks?' + params;
}

function topPriorityPath(n, adminUserId, algorithm) {
  const params = new URLSearchParams({ n });
  if (adminUserId != null) {
    params.set('userId', adminUserId);
    params.set('algorithm', algorithm);
    return '/admin/tasks/top-priority?' + params;
  }
  return '/tasks/top-priority?' + params;
}

function recommendedPath(ids = null) {
  if (ids === null) return '/tasks/recommended';
  const unique = [...new Set(ids)];
  if (!unique.length || unique.some(id => !Number.isSafeInteger(id) || id < 1)) throw new Error('Выберите хотя бы одну доступную задачу.');
  return '/tasks/recommended?' + new URLSearchParams({taskIds: unique.join(',')});
}

// Планирование зависимостей без записи на сервер: проверяем весь доступный граф.
function planDependencyChanges(tasks, additions, removals = []) {
  const graph = new Map(tasks.map(task => [task.id, new Set((task.dependencies || []).map(dep => dep.id))]));
  const deleted = [];
  for (const edge of removals) {
    if (graph.get(edge.taskId)?.delete(edge.dependencyId)) deleted.push(edge);
  }
  function reaches(from, target) {
    const seen = new Set(), pending = [from];
    while (pending.length) {
      const id = pending.pop();
      if (id === target) return true;
      if (seen.has(id)) continue;
      seen.add(id); pending.push(...(graph.get(id) || []));
    }
    return false;
  }
  const added = [];
  for (const edge of additions) {
    const { taskId, dependencyId } = edge;
    if (taskId === dependencyId) throw new Error('Задача не может зависеть от самой себя.');
    if (!graph.has(taskId)) throw new Error('Одна из выбранных задач больше недоступна.');
    if (graph.get(taskId).has(dependencyId)) continue;
    if (!graph.has(dependencyId)) throw new Error('Одна из выбранных задач больше недоступна.');
    if (reaches(dependencyId, taskId)) throw new Error('Выбранные связи образуют цикл зависимостей. Измените выбор или порядок.');
    graph.get(taskId).add(dependencyId); added.push(edge);
  }
  return { additions: added, removals: deleted };
}

// Независимые предшественники/последователи не обязаны выполняться по очереди.
function relativeEdges(anchor, before, after, orderedBefore = false, orderedAfter = false) {
  const edges = [...before.map(dependencyId => ({taskId: anchor, dependencyId})),
    ...after.map(taskId => ({taskId, dependencyId: anchor}))];
  for (const [ids, ordered] of [[before, orderedBefore], [after, orderedAfter]]) {
    if (ordered) for (let i = 1; i < ids.length; i++) edges.push({taskId: ids[i], dependencyId: ids[i-1]});
  }
  return edges;
}

// Предварительная проверка использует тот же граф, что и сохранение.
function dependencyChoiceAllowed(tasks, additions, removals = []) {
  try { planDependencyChanges(tasks, additions, removals); return true; }
  catch { return false; }
}

// При строгом порядке ищем допустимое место, не переставляя уже выбранные задачи.
function insertDependencyChoice(ids, id, valid, ordered = false) {
  if (ids.includes(id)) return [...ids];
  for (let index = ids.length; index >= (ordered ? 0 : ids.length); index--) {
    const next = [...ids.slice(0,index), id, ...ids.slice(index)];
    if (valid(next)) return next;
  }
  return null;
}

function orderDependencyGroup(ids, valid) {
  let result = [];
  for (const id of ids) {
    result = insertDependencyChoice(result, id, valid, true);
    if (!result) return null;
  }
  return result;
}

function relativeRemovals(anchor, initialBefore, initialAfter, before, after) {
  return [...initialBefore.filter(id => !before.includes(id)).map(dependencyId => ({taskId: anchor, dependencyId})),
    ...initialAfter.filter(id => !after.includes(id)).map(taskId => ({taskId, dependencyId: anchor}))];
}

async function checkDependencyPermissions(plan, user, newId = null) {
  if (user.role === 'ADMIN') return;
  const ids = [...new Set([...plan.additions, ...plan.removals].map(edge => edge.taskId))].filter(id => id !== newId);
  for (const id of ids) {
    const full = await api('/tasks/' + id);
    const role = full.members?.find(member => member.userId === user.id)?.role;
    if (!['owner', 'editor'].includes(role)) throw new Error('Нет прав менять связи задачи «' + full.name + '».');
  }
}

async function writeDependencyChanges(plan, anchor, actualId) {
  const resolve = id => id === anchor ? actualId : id;
  let done = 0;
  try {
    for (const [method, edges] of [['DELETE', plan.removals], ['POST', plan.additions]]) {
      for (const {taskId, dependencyId} of edges) {
        await api('/tasks/' + resolve(taskId) + '/dependencies/' + resolve(dependencyId), method);
        done++;
      }
    }
  } catch (err) {
    throw new Error((done ? 'Уже сохранено изменений связей: ' + done + '. ' : '') + err.message);
  }
}

function planChain(selected, tasks) {
  if (selected.length < 2 || new Set(selected).size !== selected.length) throw new Error('Выберите не менее двух разных задач.');
  const graph = new Map(tasks.map(task => [task.id, new Set((task.dependencies || []).map(dep => dep.id))]));
  if (selected.some(id => !graph.has(id))) throw new Error('Одна из выбранных задач больше недоступна.');
  function reaches(from, target) {
    const seen = new Set(); const pending = [from];
    while (pending.length) { const id = pending.pop(); if (id === target) return true; if (seen.has(id)) continue; seen.add(id); pending.push(...(graph.get(id) || [])); }
    return false;
  }
  const edges = [];
  for (let index = 1; index < selected.length; index += 1) {
    const taskId = selected[index], dependencyId = selected[index - 1];
    if (graph.get(taskId).has(dependencyId)) continue;
    if (reaches(dependencyId, taskId)) throw new Error('Выбранный порядок образует цикл зависимостей. Измените последовательность.');
    graph.get(taskId).add(dependencyId); edges.push({taskId,dependencyId});
  }
  return edges;
}


// Связи направленные: dependency выполняется перед task.
function directLinks(task, tasks) {
  const before = [...new Map((task.dependencies || []).map(dep => [dep.id, dep])).values()];
  const after = [...new Map(tasks.filter(item => item.id !== task.id && (item.dependencies || []).some(dep => dep.id === task.id)).map(item => [item.id, item])).values()];
  return { before, after };
}

// Only PRIORITY, DEADLINE and NAME are supported by the server's TaskSortField enum.
const serverSortFields = new Set(['PRIORITY', 'DEADLINE', 'NAME']);
const collator = new Intl.Collator('ru', { numeric: true, sensitivity: 'base' });
function sortClientTasks(tasks, field, direction) {
  if (!['CREATED_AT', 'TAGS'].includes(field)) return tasks;
  // Вычисляем ключи один раз; отсутствующие значения всегда оставляем в конце.
  const value = task => {
    if (field === 'CREATED_AT') {
      const timestamp = task.createdAt ? Date.parse(task.createdAt) : NaN;
      return Number.isFinite(timestamp) ? timestamp : null;
    }
    const names = (task.tags || []).map(tag => tag.name).filter(name => typeof name === 'string' && name.trim()).sort(collator.compare);
    return names.length ? names : null;
  };
  const compareTags = (a, b) => {
    for (let i = 0; i < Math.min(a.length, b.length); i++) {
      const diff = collator.compare(a[i], b[i]);
      if (diff) return diff;
    }
    return a.length - b.length;
  };
  return tasks.map((task, index) => ({task, index, key: value(task)})).sort((a, b) => {
    if (a.key === null || b.key === null) {
      if (a.key === b.key) return a.index - b.index;
      return a.key === null ? 1 : -1;
    }
    const diff = field === 'CREATED_AT' ? a.key - b.key : compareTags(a.key, b.key);
    return (direction === 'DESC' ? -diff : diff) || a.index - b.index;
  }).map(item => item.task);
}

// Компоненты интерфейса.

const statuses = { planned: 'Запланирована', started: 'В работе', completed: 'Выполнена' };
const algorithms = { BST: 'Дерево поиска (BST)', QUICK: 'Быстрая сортировка', MERGE: 'Слиянием', INSERTION: 'Вставками' };
const roleLabels = { owner: 'Владелец', editor: 'Редактор', viewer: 'Читатель' };
const invalidCredentialsMessage = 'Неверный логин или пароль';
const milliseconds = new Intl.NumberFormat('ru-RU', { maximumFractionDigits: 6 });

function BrandLogo() {
  return <img className="taskflow-logo" src={process.env.PUBLIC_URL + '/taskflow-logo.webp'} alt="" width="44" height="44" />;
}

function ExecutionTime({ label, value }) {
  if (!Number.isFinite(value) || value < 0) return null;
  return <p className="execution-time">{label} <strong>{milliseconds.format(value)} мс</strong></p>;
}

function formatDuration(minutes) {
  if (!Number.isInteger(minutes) || minutes <= 0) return '';
  const h = Math.floor(minutes / 60), m = minutes % 60;
  return [h ? h + ' ч' : '', m ? m + ' мин' : ''].filter(Boolean).join(' ');
}
function DurationLabel({ task }) {
  const duration = formatDuration(task.estimatedDurationMinutes);
  return duration ? <span className="duration-chip" title="Предполагаемая длительность">◷ {duration}</span> : null;
}
function TaskStatus({ status }) {
  return <span className={`task-status task-status-${status}`}>{statuses[status]}</span>;
}

function TaskStatusPicker({ task, onChange, disabled = false, readOnly = false }) {
  if (readOnly || !onChange) return <TaskStatus status={task.status}/>;
  return <select className={`task-status task-status-${task.status} task-status-picker`} value={task.status}
    aria-label={'Изменить статус задачи «' + task.name + '»'} title="Изменить статус" disabled={disabled}
    onChange={event => onChange(task, event.target.value)}>
    {Object.entries(statuses).map(([key,title]) => <option key={key} value={key}>{title}</option>)}
  </select>;
}

function Auth({ onLogin, register, onSwitch }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  async function submit(event) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const credentials = { username: form.get('username').trim(), password: form.get('password') };
    setError('');
    if (!register && (!credentials.username || !credentials.password.trim())) {
      setError(invalidCredentialsMessage);
      return;
    }
    setBusy(true);
    let registered = false;
    try {
      // Регистрация создаёт учётную запись. Сессию открывает отдельный запрос входа.
      if (register) {
        await api('/auth/register', 'POST', credentials);
        registered = true;
      }
      onLogin(await api('/auth/login', 'POST', credentials));
    } catch (err) {
      const loginFailed = !register || registered;
      const invalidCredentials = loginFailed && (err.status === 400 || err.status === 401 || err.code === 'INVALID_CREDENTIALS');
      const message = invalidCredentials ? invalidCredentialsMessage : err.message;
      if (registered) onSwitch(false, true);
      setError(registered ? 'Аккаунт создан. Попробуй войти вручную. ' + message : message);
    } finally {
      setBusy(false);
    }
  }

  // Ограничения создания учётной записи не применяются к форме входа.
  const usernameRules = register ? { required: true, maxLength: 50 } : {};
  const passwordRules = register ? { required: true, minLength: 8, maxLength: 32 } : {};

  return <main className="auth"><form className="panel stack" onSubmit={submit} noValidate={!register}>
    <h1 className="taskflow-brand"><BrandLogo />Taskflow</h1>
    <h2>{register ? 'Регистрация' : 'Вход'}</h2>
    <label>Логин<input name="username" autoComplete="username" {...usernameRules} /></label>
    <label>Пароль<input name="password" type="password" autoComplete={register ? 'new-password' : 'current-password'} {...passwordRules} aria-describedby={register ? 'registration-password-hint' : undefined} />
      {register && <small id="registration-password-hint">Пароль должен содержать от 8 до 32 символов.</small>}
    </label>
    {error && <p role="alert">{error}</p>}
    <button disabled={busy}>{register ? 'Создать аккаунт и войти' : 'Войти'}</button>
    <button disabled={busy} type="button" className="secondary" onClick={() => { setError(''); onSwitch(!register); }}>
      {register ? 'Уже есть аккаунт' : 'Зарегистрироваться'}
    </button>
  </form></main>;
}

function DependencyGroup({ title, help, choices, selected, otherSelected, onChange, ordered, onOrdered, canChoose }) {
  const [search, setSearch] = useState('');
  const names = new Map(choices.map(item => [item.id, item.name]));
  const shown = choices.filter(item => selected.includes(item.id) || item.name.toLocaleLowerCase('ru').includes(search.trim().toLocaleLowerCase('ru')));
  const valid = (ids, strict = ordered) => canChoose(ids, strict);
  const candidates = new Map(shown.map(item => [item.id, selected.includes(item.id) || otherSelected.includes(item.id) ? null : insertDependencyChoice(selected, item.id, ids => valid(ids), ordered)]));
  const orderOption = !ordered && selected.length > 1 ? orderDependencyGroup(selected, ids => valid(ids, true)) : null;
  function moved(index, delta) {
    const next = [...selected];
    [next[index], next[index + delta]] = [next[index + delta], next[index]];
    return next;
  }
  function move(index, delta) {
    const next = moved(index, delta);
    if (valid(next)) onChange(next);
  }
  return <section className="dependency-group stack">
    <h3>{title} ({selected.length})</h3><p>{help}</p>
    <label>Найти задачу<input type="search" value={search} onChange={event => setSearch(event.target.value)} placeholder="Название задачи"/></label>
    {shown.length ? <div className="choice-list compact-choice-list" tabIndex={0} role="group" aria-label={title}>{shown.map(item => {
      const checked = selected.includes(item.id), opposite = otherSelected.includes(item.id), next = candidates.get(item.id);
      const unavailable = !checked && (opposite || !next);
      return <label className={'check-option' + (unavailable ? ' unavailable-choice' : '')} key={item.id}>
        <input type="checkbox" checked={checked} disabled={unavailable} onChange={event => onChange(event.target.checked ? next : selected.filter(id => id !== item.id))}/>
        <span className="record-name" title={item.name}>{item.name}</span>
        {unavailable && <small>{opposite ? 'В другом направлении' : 'Создаст цикл'}</small>}
      </label>;
    })}</div> : <small>Нет задач по текущим условиям.</small>}
    {selected.length > 1 && <>
      <label className="check-option dependency-order-toggle"><input type="checkbox" checked={ordered} disabled={!ordered && !orderOption} onChange={event => { if (event.target.checked && orderOption) onChange(orderOption); onOrdered(event.target.checked); }}/>Задать порядок внутри этой группы</label>
      {ordered ? <><ol className="chain-list compact-chain-list">{selected.map((id,i) => <li className="row" key={id}><span className="record-name">{i+1}. {names.get(id) || 'Недоступная задача'}</span><button type="button" className="secondary" disabled={i === 0 || !valid(moved(i,-1))} aria-label="Переместить выше" onClick={() => move(i,-1)}>↑</button><button type="button" className="secondary" disabled={i === selected.length - 1 || !valid(moved(i,1))} aria-label="Переместить ниже" onClick={() => move(i,1)}>↓</button></li>)}</ol><p className="chain-preview compact-chain-preview">{selected.map(id => names.get(id) || 'Недоступная задача').join(' → ')}</p></> : <small>{orderOption ? 'Порядок между выбранными задачами не задаётся.' : 'Строгий порядок недоступен при текущих связях.'} Учитываются существующие зависимости.</small>}
    </>}
  </section>;
}

// Новый API возвращает ownerUserId. Старый API возвращал только id и name.
const legacySystemTags = new Map([['1', 'Работа'], ['2', 'Учёба'], ['3', 'Личное'], ['4', 'Важное']]);
function isSystemTag(tag) {
  return tag.ownerUserId === null || (tag.ownerUserId === undefined && legacySystemTags.get(String(tag.id)) === tag.name);
}
function canManageTag(tag, user) {
  if (isSystemTag(tag) || user?.id == null) return false;
  if (tag.ownerUserId !== undefined) return tag.ownerUserId !== null && String(tag.ownerUserId) === String(user.id);
  return tag.legacyAssignable === true;
}
// Совместимость только для личного справочника: ASSIGNABLE содержит общие и свои теги.
// Для VISIBLE сверяем принадлежность с ASSIGNABLE; чужие теги не становятся редактируемыми.
async function loadPersonalTags(scope) {
  const items = await api('/tags?scope=' + scope);
  if (!items.length || !items.every(tag => tag.ownerUserId === undefined)) return items;
  const assignable = scope === 'ASSIGNABLE' ? items : await api('/tags?scope=ASSIGNABLE');
  const ids = new Set(assignable.filter(tag => !isSystemTag(tag) && tag.ownerUserId === undefined).map(tag => String(tag.id)));
  return items.map(tag => ({ ...tag, legacyAssignable: !isSystemTag(tag) && ids.has(String(tag.id)) }));
}

function SystemTagLabel({ tag }) {
  return isSystemTag(tag) ? <small className="system-tag-label" title="Системный тег: нельзя переименовать или удалить">Системный · неизменяемый</small> : null;
}

// Нативное раскрытие сохраняет состояние полей при сворачивании.
function FormSection({ title, count, sectionRef, children }) {
  return <details ref={sectionRef} className="form-disclosure" onInvalidCapture={event => { event.currentTarget.open = true; }}>
    <summary className="form-disclosure-title"><span>{title}</span>{count > 0 && <small className="form-disclosure-count">{count}</small>}<svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><path d="m6 9 6 6 6-6"/></svg></summary>
    <div className="stack form-disclosure-body">{children}</div>
  </details>;
}

function TaskForm({ task, onSave, onCancel, tags = [], directory, user, allTasks = [], adminCreate = false }) {
  const dialog = useRef(null);
  const saving = useRef(false);
  const tagsSection = useRef(null);
  const dependenciesSection = useRef(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  const canManageMembers = !task || user.role === 'ADMIN' || (task.members || []).some(member => member.userId === user.id && member.role === 'owner');
  const memberDirectory = directory === null ? null : [...new Map([...(directory || []), ...(task?.members || []).map(member => ({id: member.userId, username: member.username}))].map(item => [item.id, item])).values()];
  const [newMembers, setNewMembers] = useState([]);
  const [memberChanges, setMemberChanges] = useState({});
  const [ownerId, setOwnerId] = useState(user.id);
  const [initialBefore] = useState(() => (task?.dependencies || []).map(item => item.id));
  const [initialAfter] = useState(() => task ? directLinks(task, allTasks).after.map(item => item.id) : []);
  const [dependencies, setDependencies] = useState(initialBefore);
  const [successors, setSuccessors] = useState(initialAfter);
  const [orderedBefore, setOrderedBefore] = useState(false);
  const [orderedAfter, setOrderedAfter] = useState(false);
  const dependencyChoices = [...new Map([...allTasks, ...(task?.dependencies || [])].map(item => [item.id, item])).values()].filter(item => item.id !== task?.id);
  const anchor = task?.id ?? 0;
  const dependencyGraph = [...allTasks, ...dependencyChoices.filter(item => !allTasks.some(t => t.id === item.id)), task || {id: anchor, dependencies: []}];
  const validDependencies = (before, after, strictBefore, strictAfter) => dependencyChoiceAllowed(dependencyGraph,
    relativeEdges(anchor, before, after, strictBefore, strictAfter), relativeRemovals(anchor, initialBefore, initialAfter, before, after));
  const dependenciesValid = validDependencies(dependencies, successors, orderedBefore, orderedAfter);
  useEffect(() => { if (!dependenciesValid && dependenciesSection.current) dependenciesSection.current.open = true; }, [dependenciesValid]);
  const [selectedTags, setSelectedTags] = useState((task?.tags || []).map(tag => tag.id));
  const [newTags, setNewTags] = useState([]);
  const [tagName, setTagName] = useState('');
  const assignableTagIds = new Set(tags.map(tag => tag.id));
  // Чужие теги могут уже находиться на совместной задаче, хотя их нет в ASSIGNABLE.
  const attachedOnlyTags = (task?.tags || []).filter(tag => !assignableTagIds.has(tag.id));
  function toggleTag(id, checked) {
    setSelectedTags(ids => checked ? [...new Set([...ids, id])] : ids.filter(value => value !== id));
  }
  function queueTag() {
    const name = tagName.trim();
    if (!name) return;
    const sameName = tag => tag.name.toLocaleLowerCase('ru') === name.toLocaleLowerCase('ru');
    // Повторный ввод уже прикреплённого тега не должен создавать его копию.
    const existing = (task?.tags || []).find(sameName) || tags.find(sameName);
    if (existing) toggleTag(existing.id, true);
    else if (!newTags.some(tag => tag.toLocaleLowerCase('ru') === name.toLocaleLowerCase('ru'))) setNewTags(items => [...items, name]);
    setTagName('');
  }

  // showModal переносит фокус в форму и блокирует взаимодействие со списком за окном.
  useEffect(() => {
    const element = dialog.current;
    element.showModal();
    return () => element.close();
  }, []);

  async function submit(event) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const name = form.get('name').trim();
    if (saving.current || busy) return;
    if (!dependenciesValid) { if (dependenciesSection.current) dependenciesSection.current.open = true; setError('Измените выбор связей: текущий набор содержит цикл или недоступную задачу.'); return; }
    if (!name) { setError('Введи название задачи.'); return; }
    if (tagName.trim()) { if (tagsSection.current) tagsSection.current.open = true; setError('Добавьте введённый тег в задачу кнопкой «Добавить тег в задачу» или очистите поле.'); return; }
    if (!task && !form.get('deadline')) { setError('Укажи срок выполнения.'); return; }
    const values = { name, description: form.get('description') };
    values.priority = Number(form.get('priority'));
    values.deadline = task && form.get('deadline') === localDateTime(task.deadline) ? task.deadline : form.get('deadline') ? new Date(form.get('deadline')).toISOString() : null;
    const hours = Number(form.get('durationHours') || 0);
    const minutes = Number(form.get('durationMinutes') || 0);
    const duration = hours * 60 + minutes;
    if (!Number.isInteger(duration) || duration < 0 || duration > 2147483647) { setError('Укажите допустимую длительность.'); return; }
    values.estimatedDurationMinutes = duration || null;
    values.status = form.get('status');
    // Сравниваем с исходной формой; перед PUT объединяем изменения с актуальным ответом сервера.
    const changes = task
      ? Object.fromEntries(Object.entries(values).filter(([key, value]) => value !== task[key]))
      : values;
    saving.current = true;
    setBusy(true);
    setError('');
    try { await onSave(changes, { selectedTags, newTags, newMembers: newMembers.filter(member => member.userId !== ownerId || !adminCreate), dependencies, successors, initialBefore, initialAfter, orderedBefore, orderedAfter, ownerId, memberChanges }); } catch (err) { setError(err.message); } finally { saving.current = false; setBusy(false); }
  }
  return <dialog ref={dialog} className="panel task-form-dialog" aria-labelledby="task-form-title"
    onCancel={event => { event.preventDefault(); if (!busy) onCancel(); }}>
    <form className="stack" onSubmit={submit} aria-busy={busy}>
      <h2 id="task-form-title">{task ? 'Редактирование задачи' : 'Новая задача'}</h2>
      <fieldset className="task-form-body stack" disabled={busy}>
      {adminCreate && !task && <label>Владелец новой задачи<select required value={ownerId} onChange={event => setOwnerId(Number(event.target.value))}>{(directory || [user]).map(item => <option value={item.id} key={item.id}>{item.username}</option>)}</select></label>}
      <label>Название<input name="name" defaultValue={task?.name} maxLength={255} required /></label>
      <label>Описание<textarea name="description" defaultValue={task?.description} maxLength={5000} rows={3} /></label>
      <div className="task-form-fields">
        <label>Приоритет<input name="priority" type="number" min="0" max="10" defaultValue={task?.priority ?? 5} required /></label>
        <label>Срок выполнения {(!task || task.deadline) && '*'}<input name="deadline" type="datetime-local" defaultValue={localDateTime(task?.deadline)} required={!task || Boolean(task.deadline)} /></label>
        <label>Статус<select name="status" defaultValue={task?.status || 'planned'}>{Object.entries(statuses).map(([key,title]) => <option key={key} value={key}>{title}</option>)}</select></label>
      </div>
      <div className="duration-field"><span className="duration-label">Длительность <small>необязательно</small></span><div className="duration-inputs"><label>Часы<input name="durationHours" type="number" min="0" max="35791394" step="1" placeholder="0" defaultValue={task?.estimatedDurationMinutes ? Math.floor(task.estimatedDurationMinutes / 60) : ''}/></label><label>Минуты<input name="durationMinutes" type="number" min="0" max="59" step="1" placeholder="0" defaultValue={task?.estimatedDurationMinutes ? task.estimatedDurationMinutes % 60 : ''}/></label></div></div>
      <FormSection title="Совместное выполнение" count={(task?.members || []).filter(member => member.role !== 'owner' && memberChanges[member.userId] !== null).length + newMembers.filter(member => !adminCreate || member.userId !== ownerId).length}>
        <p>Добавьте участников, которые смогут работать над задачей или просматривать её.</p>
        {canManageMembers ? <>
        {(task?.members || []).map(member => {
          const role = Object.prototype.hasOwnProperty.call(memberChanges, member.userId) ? memberChanges[member.userId] : member.role;
          return <div className="member-edit-row" key={member.userId}><strong>{member.username}</strong>
            {member.role === 'owner' ? <span className="task-role">Владелец</span> : role === null ? <><small>Доступ будет удалён</small><button type="button" className="secondary" onClick={() => setMemberChanges(changes => {const next = {...changes}; delete next[member.userId]; return next;})}>Восстановить</button></> : <><select aria-label={'Роль ' + member.username} value={role} onChange={event => {const value=event.target.value;setMemberChanges(changes => {const next={...changes};if(value===member.role)delete next[member.userId];else next[member.userId]=value;return next;});}}><option value="editor">Редактор</option><option value="viewer">Читатель</option></select><button type="button" className="secondary" onClick={() => setMemberChanges(changes => ({...changes,[member.userId]:null}))}>Убрать доступ</button></>}
          </div>;
        })}
        {newMembers.map(member => <div className="row" key={member.userId}><span className="record-name">{member.username || 'Участник по ID'} · {roleLabels[member.role]}</span><button type="button" className="secondary" onClick={() => setNewMembers(items => items.filter(item => item.userId !== member.userId))}>Убрать</button></div>)}
        <h3>Добавить участника</h3>
        <MemberPicker users={memberDirectory} allowManualId={user.role !== 'ADMIN'} selectedIds={[...(!task ? [adminCreate ? ownerId : user.id] : []), ...(task?.members || []).map(member => member.userId), ...newMembers.map(member => member.userId)]} busy={busy} onAdd={member => setNewMembers(items => [...items, member])} />
        </> : <><p>Управлять участниками может только владелец задачи (или администратор).</p>
          {(task?.members || []).map(member => <div className="row" key={member.userId}><span className="record-name">{member.username}</span><span className="task-role">{roleLabels[member.role]}</span></div>)}</>}
      </FormSection>
      <FormSection title="Теги" count={selectedTags.length + newTags.length} sectionRef={tagsSection}>
        {tags.length > 0 && <div className="stack" role="group" aria-label="Доступные для назначения теги">
          {attachedOnlyTags.length > 0 && <strong>Доступные для назначения</strong>}
          <div className="choice-list tag-choice-list" tabIndex={0} role="group" aria-label="Список доступных тегов">{tags.map(tag => <label className="check-option" key={tag.id}><input type="checkbox" checked={selectedTags.includes(tag.id)} onChange={event => toggleTag(tag.id, event.target.checked)} /><span className="tag-choice-name">{tag.name}</span><SystemTagLabel tag={tag}/></label>)}</div>
        </div>}
        {attachedOnlyTags.length > 0 && <div className="stack" role="group" aria-label="Уже назначенные теги вне доступного списка">
          <strong>Уже назначенные теги</strong>
          <small>Эти теги отсутствуют в списке доступных для назначения. Их можно оставить или убрать из задачи. После сохранения повторное назначение может быть недоступно.</small>
          <div className="choice-list tag-choice-list" tabIndex={0} role="group" aria-label="Список уже назначенных тегов">{attachedOnlyTags.map(tag => <label className="check-option" key={tag.id}><input type="checkbox" checked={selectedTags.includes(tag.id)} onChange={event => toggleTag(tag.id, event.target.checked)} /><span className="tag-choice-name">{tag.name}</span><SystemTagLabel tag={tag}/></label>)}</div>
        </div>}
        <div className="row">{newTags.map(name => <span className="tag" key={name}>{name}<button type="button" className="secondary" aria-label={'Убрать новый тег ' + name} onClick={() => setNewTags(items => items.filter(item => item !== name))}>×</button></span>)}</div>
        <label>Свой тег<input value={tagName} maxLength={50} onChange={event => setTagName(event.target.value)} onKeyDown={event => { if (event.key === 'Enter') { event.preventDefault(); queueTag(); } }} /></label><button type="button" className="secondary" disabled={!tagName.trim() || busy} onClick={queueTag}>Добавить тег в задачу</button>
      </FormSection>
      <FormSection title="Связи с другими задачами" count={dependencies.length + successors.length} sectionRef={dependenciesSection}>
        <p>Выберите, что выполнить до или после этой задачи. Порядок внутри каждой группы можно указать, только если он важен.</p>
        <DependencyGroup title="Выполнить до этой задачи" help="Все выбранные задачи должны завершиться раньше текущей." choices={dependencyChoices} selected={dependencies} otherSelected={successors} onChange={ids => {setDependencies(ids); setError('');}} ordered={orderedBefore} onOrdered={setOrderedBefore} canChoose={(ids,strict) => validDependencies(ids, successors, strict, orderedAfter)}/>
        <DependencyGroup title="Выполнить после этой задачи" help="Выбранные задачи будут зависеть от текущей." choices={dependencyChoices} selected={successors} otherSelected={dependencies} onChange={ids => {setSuccessors(ids); setError('');}} ordered={orderedAfter} onOrdered={setOrderedAfter} canChoose={(ids,strict) => validDependencies(dependencies, ids, orderedBefore, strict)}/>
        {!dependenciesValid && <p role="alert">Текущий выбор несовместим с сохранёнными связями. Уберите конфликтующую задачу.</p>}
        <small>Строгий порядок добавляет зависимости между выбранными задачами. Выключение режима не удаляет их автоматически. Изменять связи можно только у задач, на которые у вас есть права.</small>
      </FormSection>

      </fieldset>
      {error && <p role="alert">{error}</p>}
      <div className="row">
        <button disabled={busy || !dependenciesValid}>{busy ? 'Сохраняю…' : 'Сохранить'}</button>
        <button disabled={busy} type="button" className="secondary" onClick={onCancel}>Отмена</button>
      </div>
    </form>
  </dialog>;
}

function MemberPicker({ users, selectedIds = [], onAdd, busy, allowManualId = false }) {
  const [search, setSearch] = useState('');
  const [selected, setSelected] = useState('');
  const [role, setRole] = useState('editor');
  const [manual, setManual] = useState(false);
  const manualMode = allowManualId && manual;
  const choices = (users || []).filter(item => !selectedIds.includes(item.id) && item.username.toLocaleLowerCase('ru').includes(search.trim().toLocaleLowerCase('ru')));
  const valid = Number.isSafeInteger(Number(selected)) && Number(selected) >= 1 && !selectedIds.includes(Number(selected)) && (manualMode || choices.some(item => item.id === Number(selected)));
  return <div className="stack">
    {manualMode ? <label>ID участника (временный способ)<input type="number" min="1" max={Number.MAX_SAFE_INTEGER} step="1" value={selected} onChange={event => setSelected(event.target.value)} /></label> : <>
      <label>Имя или логин участника<input type="search" value={search} onChange={event => {setSearch(event.target.value);setSelected('');}} placeholder="Введите имя пользователя" /></label>
      <label>Выбрать пользователя<select value={selected} onChange={event => setSelected(event.target.value)}><option value="">{users === null ? 'Загрузка справочника…' : choices.length ? 'Выберите пользователя' : 'Совпадений нет'}</option>{choices.map(item => <option value={item.id} key={item.id}>{item.username}</option>)}</select></label>
    </>}
    {allowManualId && <><small>По имени доступны участники уже доступных вам задач. Сервер пока не предоставляет поиск всех пользователей для обычной роли.</small><button type="button" className="secondary" disabled={busy} onClick={() => {setManual(value => !value);setSelected('');setSearch('');}}>{manualMode ? 'Вернуться к поиску по имени' : 'Нет в списке? Добавить по ID'}</button></>}
    <label>Роль<select value={role} onChange={event => setRole(event.target.value)}><option value="editor">Редактор</option><option value="viewer">Читатель</option></select></label>
    <button type="button" disabled={busy || !valid} onClick={() => {onAdd({userId:Number(selected),role,username:choices.find(item=>item.id===Number(selected))?.username});setSelected('');setSearch('');}}>Добавить участника</button>
  </div>;
}

function TaskDetails({ task, onClose, onStatusChange, statusBusy, readOnly }) {
  return <section className="panel stack task-detail-page" aria-labelledby="task-details-title">
    <header className="row heading"><h1 id="task-details-title">{task.name}</h1><button type="button" className="secondary" onClick={onClose}>К списку задач</button></header>
    <div className="row"><TaskStatusPicker task={task} onChange={onStatusChange} disabled={statusBusy} readOnly={readOnly}/><span className="task-role">Приоритет {task.priority}</span><DurationLabel task={task}/></div>
    <dl className="detail-meta"><div><dt>Срок выполнения</dt><dd>{task.deadline ? new Date(task.deadline).toLocaleString('ru-RU') : 'Не указан'}</dd></div><div><dt>Дата создания</dt><dd>{task.createdAt ? new Date(task.createdAt).toLocaleString('ru-RU') : 'Не указана'}</dd></div></dl>
    <h2>Описание</h2><p className="note">{task.description || 'У задачи пока нет описания.'}</p>
    <h2>Предшествующие задачи</h2>{task.dependencies.length ? <ul className="record-list">{task.dependencies.map(dep => <li className="row" key={dep.id}><span className="record-name">{dep.name}</span><TaskStatus status={dep.status}/></li>)}</ul> : <p>Нет зависимостей.</p>}
    <h2>Теги</h2><div className="row">{task.tags.length ? task.tags.map(tag => <span className="tag" key={tag.id}>{tag.name}</span>) : 'Нет тегов.'}</div>
    <h2>Участники</h2><ul className="record-list">{task.members.map(member => <li key={member.userId} className="row"><span className="record-name">{member.username}</span><span className="task-role">{roleLabels[member.role]}</span></li>)}</ul>
  </section>;
}

// Описание отсутствует в кратком списке: запрашиваем его только при раскрытии.
function TaskDescription({ taskId, children, revision = 0 }) {
  const [open, setOpen] = useState(false);
  const [result, setResult] = useState(null);
  const [error, setError] = useState('');
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    if (!open) return;
    setResult(null); setError('');
    let active = true;
    const controller = new AbortController();
    api('/tasks/' + taskId, 'GET', undefined, controller.signal).then(data => { if (active) setResult(data); })
      .catch(err => { if (active) setError(err.message); });
    return () => { active = false; controller.abort(); };
  }, [open, taskId, attempt, revision]);
  function toggle() {
    setResult(null); setError(''); setOpen(value => !value);
  }
  return <div className="task-reading stack">
    <div className="row task-actions">
      <button type="button" className="secondary read-action" aria-expanded={open} onClick={toggle}>{open ? 'Свернуть описание' : 'Читать описание'}</button>
      {children}
    </div>
    {open && <section className="task-description" aria-label="Описание задачи">
      <h3>Описание</h3>
      {error ? <><p role="alert">{error}</p><button type="button" className="secondary" onClick={() => {setError('');setAttempt(n => n+1);}}>Повторить</button></> : result ? <p className="note">{result.description?.trim() ? result.description : 'У задачи пока нет описания.'}</p> : <p role="status">Загружаю описание…</p>}
    </section>}
  </div>;
}

function TaskLinkSummary({ task, allTasks }) {
  const {before, after} = directLinks(task, allTasks);
  if (!before.length && !after.length) return null;
  const render = items => <ul className="record-list">{items.map(item => <li key={item.id} className="row"><span className="record-name">{item.name}</span><TaskStatus status={item.status}/></li>)}</ul>;
  return <section className="task-link-summary" aria-label="Связанные задачи">
    <div><strong>Выполнить до этой задачи</strong>{before.length ? render(before) : <small>Нет предшествующих задач.</small>}</div>
    <div><strong>Выполнить после этой задачи</strong>{after.length ? render(after) : <small>Нет последующих доступных задач.</small>}</div>
  </section>;
}

function TaskLinkDisclosure({ task, allTasks = [], children }) {
  const [open, setOpen] = useState(false);
  const {before, after} = directLinks(task, allTasks);
  const hasLinks = before.length > 0 || after.length > 0;
  const blocked = task.status !== 'completed' && before.some(dep => dep.status !== 'completed');
  return <div className="task-links-disclosure stack">
    <div className="task-link-heading">
      <div className="task-link-heading-content">{children}</div>
      {hasLinks && <button type="button" className={'secondary task-links-toggle' + (blocked ? ' is-blocked' : '')} aria-expanded={open} aria-label={open ? 'Свернуть связи задач' : 'Показать связи задач'} title={open ? 'Свернуть связи' : 'Показать связи задач'} onClick={() => setOpen(value => !value)}>
        {blocked ? <span aria-hidden="true">!</span> : <svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round"><path d="M10 13.5a4.5 4.5 0 0 0 6.4 0l3.2-3.2a4.5 4.5 0 0 0-6.4-6.4l-1.6 1.6M14 10.5a4.5 4.5 0 0 0-6.4 0l-3.2 3.2a4.5 4.5 0 0 0 6.4 6.4l1.6-1.6"/></svg>}
      </button>}
    </div>
    {open && hasLinks && <TaskLinkSummary task={task} allTasks={allTasks}/>}
  </div>;
}

function TaskRanking({ tasks, allTasks, showLinks = true, dataRevision }) {
  if (!tasks.length) return <p className="insight-empty">Задач пока нет.</p>;
  return <ol className="ranking-list" role="list">
    {tasks.map((task, index) => <li key={task.id}>
      <span className="ranking-position" aria-hidden="true">{index + 1}</span>
      <div className="ranking-task">
        {showLinks ? <TaskLinkDisclosure task={task} allTasks={allTasks}><h2 className="task-name">{task.name}</h2></TaskLinkDisclosure> : <h2 className="task-name">{task.name}</h2>}
        <div className="row"><span className="task-role">Приоритет {task.priority}</span><DurationLabel task={task}/></div>
        <TaskDescription taskId={task.id} revision={dataRevision}/>
      </div>
    </li>)}
  </ol>;
}

const priorityColors = ['#475569','#0369a1','#087f8c','#0c7665','#3f7627','#697b14','#967013','#ad5d16','#b84026','#ad2844','#7d204f'];
function TaskStatistics({ data }) {
  const distribution = Object.entries(data.priorityDistribution || {}).map(([priority,count]) => ({ priority:Number(priority), count:Number(count) })).filter(item => item.count > 0).sort((a,b) => b.priority-a.priority);
  const total = distribution.reduce((sum,item) => sum + item.count,0);
  return <>
    <dl className="statistics-summary"><div><dt>Всего задач</dt><dd>{data.total}</dd></div>
      {Object.entries(statuses).map(([status,title]) => <div key={status} className={'task-status-' + status}><dt>{title}</dt><dd>{data[status]}</dd></div>)}
      <div><dt>Не выполнено</dt><dd>{data.started + data.planned}</dd></div>
    </dl>
    <section className="priority-distribution stack" aria-labelledby="distribution-heading"><h2 id="distribution-heading">Распределение по приоритетам</h2>
      {total ? <><div className="priority-bar" role="group" aria-label="Распределение по приоритетам">{distribution.map(({priority,count}) => {
        const percentage = (count / total * 100).toLocaleString('ru-RU',{maximumFractionDigits:1});
        const title = 'Приоритет ' + priority + ': ' + count + ' задач (' + percentage + '%)';
        return <div key={priority} className="priority-segment" style={{flex:count,background:priorityColors[priority] || '#475569'}} tabIndex={0} aria-label={title} title={title}><span className="priority-tip">{title}</span></div>;
      })}</div><div className="priority-legend">{distribution.map(({priority,count}) => <div className="row" key={priority}><span className="priority-swatch" style={{background:priorityColors[priority] || '#475569'}}/><span>Приоритет {priority}</span><strong>{count}</strong></div>)}</div></> : <p>Пока нет задач для статистики.</p>}
    </section>
  </>;
}

function Insights({ tab, adminUserId, allTasks, listReady, listError, dataRevision, onReloadList }) {
  const [algorithm, setAlgorithm] = useState('BST');
  const [count, setCount] = useState(5);
  const [countInput, setCountInput] = useState('5');
  const [selected, setSelected] = useState([]);
  const [selection, setSelection] = useState(null);
  const [mode, setMode] = useState('all');
  const [search, setSearch] = useState('');
  const [revision, setRevision] = useState(0);
  const activeTasks = allTasks.filter(task => task.status !== 'completed');
  const activeIds = new Set(activeTasks.map(task => task.id));
  const draft = selected.filter(id => activeIds.has(id));
  const matching = activeTasks.filter(task => task.name.toLocaleLowerCase('ru').includes(search.trim().toLocaleLowerCase('ru')));
  const requested = selection === null ? activeTasks : activeTasks.filter(task => selection.includes(task.id));
  const availableSelection = selection === null ? null : listReady ? selection.filter(id => activeIds.has(id)) : selection;
  const selectionKey = availableSelection === null ? null : availableSelection.join(',');

  const selectionReady = tab !== 'plan' || selectionKey === null || listReady;
  const [result, setResult] = useState(null);
  const [error, setError] = useState('');
  const returnedIds = new Set((result?.tasks || []).map(task => task.id));
  const excluded = requested.filter(task => !returnedIds.has(task.id));
  useEffect(() => {
    let active = true;
    const controller = new AbortController();
    setResult(null);
    setError('');
    if (!selectionReady) return () => controller.abort();
    if (tab === 'plan' && selectionKey === '') {
      setResult({tasks: [], executionTimeMs: null});
      return () => controller.abort();
    }
    const request = tab === 'stats' ? api('/statistics/task', 'GET', undefined, controller.signal) : fetchTaskList(tab === 'plan'
      ? recommendedPath(selectionKey === null ? null : selectionKey.split(',').map(Number))
      : topPriorityPath(count, adminUserId, algorithm), controller.signal);
    request.then(data => { if (active) setResult(data); })
      .catch(err => { if (active) setError(err.message); });
    return () => { active = false; controller.abort(); };
  }, [tab, algorithm, count, adminUserId, selectionKey, selectionReady, revision, dataRevision]);
  return <section className="panel stack">
    <h1>{tab === 'plan' ? 'Рекомендуемый порядок' : tab === 'top' ? 'Высший приоритет' : 'Статистика'}</h1>
    {tab === 'plan' && <section className="recommendation-controls stack" aria-labelledby="recommendation-heading">
      <h2 id="recommendation-heading">Какие задачи включить?</h2>
      <p>Получите порядок всех незавершённых задач или выберите нужные.</p>
      <div className="row plan-modes" role="group" aria-label="Режим рекомендаций">
        <button type="button" aria-pressed={mode === 'all'} className={mode === 'all' ? '' : 'secondary'} onClick={() => {setMode('all');setSelection(null);setRevision(n => n+1);}}>Все задачи</button>
        <button type="button" aria-pressed={mode === 'selected'} className={mode === 'selected' ? '' : 'secondary'} onClick={() => setMode('selected')}>Выбрать задачи</button>
      </div>
      {mode === 'selected' && <div className="box stack plan-selection">
        <label>Найти в списке<input type="search" value={search} onChange={event => setSearch(event.target.value)} placeholder="Название задачи" /></label>
        <div className="row heading"><strong>Выбрано: {draft.length} из {activeTasks.length}</strong><div className="row"><button type="button" className="secondary" disabled={!listReady || !matching.length} onClick={() => setSelected(ids => [...new Set([...ids, ...matching.map(task => task.id)])])}>{search.trim() ? 'Выбрать найденные' : 'Выбрать все'}</button><button type="button" className="secondary" disabled={!draft.length} onClick={() => setSelected([])}>Очистить</button></div></div>
        {listError && <div className="row"><p role="alert">Не удалось загрузить список: {listError}</p><button type="button" className="secondary" onClick={onReloadList}>Повторить загрузку</button></div>}
        {!listReady ? (listError ? null : <p role="status">Загрузка списка задач…</p>) : !matching.length ? <p>{activeTasks.length ? 'По этому названию ничего не найдено.' : 'Нет незавершённых задач.'}</p> : <div className="choice-list recommendation-choices">{matching.map(item => <label className="check-option" key={item.id}><input type="checkbox" checked={draft.includes(item.id)} onChange={event => setSelected(ids => event.target.checked ? [...new Set([...ids,item.id])] : ids.filter(id => id !== item.id))}/><span className="record-name">{item.name}</span><TaskStatus status={item.status}/></label>)}</div>}
        <button type="button" disabled={!listReady || !draft.length} onClick={() => {setSelection([...draft]);setRevision(n => n+1);}}>Рассчитать для выбранных ({draft.length})</button>
        <small>Выбор можно менять. Новый порядок появится после нажатия кнопки расчёта.</small>
      </div>}
    </section>}
    {tab === 'top' && <div className="row insight-controls">
      {adminUserId != null && <label>Алгоритм<select value={algorithm} onChange={event => setAlgorithm(event.target.value)}>{Object.entries(algorithms).map(([key, title]) => <option key={key} value={key}>{title}</option>)}</select></label>}
      <form className="row" onSubmit={event => { event.preventDefault(); setCount(Number(countInput)); }}>
        <label>Количество задач<input type="number" min="1" max="2147483647" step="1" required
          value={countInput} onChange={event => setCountInput(event.target.value)} /></label>
        <button type="submit">Показать</button>
      </form>
    </div>}
    {!selectionReady && listError ? null : error ? <div className="stack"><p role="alert">{error}</p><button type="button" className="secondary" onClick={() => setRevision(n => n+1)}>Повторить загрузку</button></div> : !result ? <p role="status">Загружаю…</p> : tab === 'stats'
      ? <TaskStatistics data={result} />
      : <>
        {adminUserId != null && <ExecutionTime label={tab === 'plan' ? 'Расчёт порядка' : 'Подбор задач'} value={result.executionTimeMs} />}
        {tab === 'plan' && <div className="row heading"><h2>{selection === null ? 'Порядок всех задач' : 'Порядок выбранных задач'}</h2><span className="task-role">В результате: {result.tasks.length}{listReady ? ' из ' + requested.length : ''}</span></div>}
        {tab === 'top' && listError && <div className="row"><p role="alert">Не удалось обновить связи задач: {listError}</p><button type="button" className="secondary" onClick={onReloadList}>Повторить загрузку</button></div>}
        <TaskRanking tasks={result.tasks} allTasks={allTasks} showLinks={tab === 'top' && listReady} dataRevision={dataRevision}/>
        {tab === 'plan' && listReady && excluded.length > 0 && <section className="box stack"><h3>Не вошли в рекомендуемый порядок ({excluded.length})</h3><p>Сервер исключил эти задачи из расчёта. Обычно это происходит, когда незавершённая предшествующая задача не включена в выбор или недоступна.</p><ul className="record-list">{excluded.map(task => <li key={task.id} className="stack"><span className="record-name">{task.name}</span><TaskDescription taskId={task.id} revision={dataRevision}/></li>)}</ul></section>}
      </>}
  </section>;
}

function LinkDialog({ task, allTasks, onClose, onLinked, user }) {
  const dialog = useRef(null);
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [selected, setSelected] = useState([task.id]);
  const [linkMode, setLinkMode] = useState('before');
  const [search, setSearch] = useState('');
  const [snapshot, setSnapshot] = useState(null);
  const [reload, setReload] = useState(0);
  const currentTask = snapshot?.task || task;
  const currentTasks = snapshot?.tasks || allTasks;
  const {before, after} = directLinks(currentTask, currentTasks);
  const beforeIds = new Set(before.map(item => item.id));
  const afterIds = new Set(after.map(item => item.id));
  const existing = new Set([...beforeIds, ...afterIds]);
  const byId = new Map([...before, ...after, ...currentTasks, currentTask].map(item => [item.id, item]));
  const choices = [...byId.values()].filter(item => item.id !== task.id && (existing.has(item.id) || selected.includes(item.id) || item.name.toLocaleLowerCase('ru').includes(search.trim().toLocaleLowerCase('ru'))));
  const graph = [...currentTasks, currentTask];
  const validSelection = (ids, mode = linkMode) => {
    if (ids.length < 2) return true;
    const rest = ids.filter(id => id !== task.id);
    if (mode === 'chain') {
      try { planChain(ids, graph); return true; } catch { return false; }
    }
    return dependencyChoiceAllowed(graph, relativeEdges(task.id, mode === 'before' ? rest : [], mode === 'after' ? rest : []));
  };
  const selectionValid = validSelection(selected);
  const nextChoice = item => insertDependencyChoice(selected, item.id, ids => validSelection(ids), linkMode === 'chain');
  const candidates = new Map(choices.filter(item => !existing.has(item.id) && !selected.includes(item.id)).map(item => [item.id, nextChoice(item)]));
  const addable = choices.filter(item => candidates.get(item.id));
  function addAll() {
    let next = [...selected];
    for (const item of addable) next = insertDependencyChoice(next, item.id, ids => validSelection(ids), linkMode === 'chain') || next;
    setSelected(next); setError('');
  }
  function changeMode(mode) {
    setLinkMode(mode); setError('');
    if (!validSelection(selected, mode)) {
      let next = [task.id];
      for (const id of selected.filter(id => id !== task.id)) next = insertDependencyChoice(next, id, ids => validSelection(ids, mode), mode === 'chain') || next;
      setSelected(next);
    }
  }
  useEffect(() => { const element = dialog.current; element.showModal(); return () => element.close(); }, []);
  useEffect(() => {
    const controller = new AbortController();
    setLoading(true); setError('');
    Promise.all([api('/tasks/' + task.id, 'GET', undefined, controller.signal), fetchTaskList('/tasks', controller.signal)])
      .then(([full, list]) => { if (!controller.signal.aborted) { setSnapshot({task:full,tasks:list.tasks}); setLoading(false); } })
      .catch(err => { if (!controller.signal.aborted) { setSnapshot(null); setLoading(false); setError(err.message); } });
    return () => controller.abort();
  }, [task.id, reload]);
  function moved(index, delta) {
    const next = [...selected]; [next[index], next[index + delta]] = [next[index + delta], next[index]]; return next;
  }
  function move(index, delta) {
    const next = moved(index, delta); if (validSelection(next)) { setSelected(next); setError(''); }
  }
  async function submit(event) {
    event.preventDefault(); if (busy || loading || !snapshot || selected.length < 2 || !selectionValid) return;
    setBusy(true); setError('');
    try {
      const [full, list] = await Promise.all([api('/tasks/' + task.id), fetchTaskList('/tasks')]);
      const graph = [...list.tasks, full];
      const ids = selected.filter(id => id !== task.id);
      const requested = linkMode === 'chain'
        ? planChain(selected, graph)
        : relativeEdges(task.id, linkMode === 'before' ? ids : [], linkMode === 'after' ? ids : []);
      const plan = planDependencyChanges(graph, requested);
      await checkDependencyPermissions(plan, user);
      await writeDependencyChanges(plan, task.id, task.id);
      await onLinked(task.id);
    } catch (err) {
      let refreshError = '';
      try {
        const [full, list] = await Promise.all([api('/tasks/' + task.id), fetchTaskList('/tasks')]);
        setSnapshot({task:full,tasks:list.tasks});
        setSelected([task.id]);
      } catch (refreshErr) { setSnapshot(null); refreshError = ' Не удалось обновить связи: ' + refreshErr.message; }
      setError(err.message + refreshError + ' Проверьте сохранённые связи и повторите при необходимости.');
      setBusy(false);
    }
  }
  return <dialog ref={dialog} className="panel link-dialog chain-dialog" aria-labelledby="link-title" onCancel={e => {e.preventDefault(); if (!busy) onClose();}}>
    <form className="stack" onSubmit={submit}>
      <h2 id="link-title">Связи задачи</h2><p className="chain-current">Текущая задача: <strong>{currentTask.name}</strong></p>
      {loading ? <p role="status">Загружаю актуальные связи…</p> : !snapshot ? <button type="button" className="secondary" onClick={() => setReload(n => n + 1)}>Повторить загрузку</button> : <>
        <section className="chain-existing" aria-label="Сохранённые связи">
          <h3>Уже связанные задачи</h3>
          {!existing.size ? <p>Прямых связей пока нет.</p> : <>
            <div className="chain-existing-group"><strong>Выполнить до этой задачи</strong>{before.length ? <ul>{before.map(item => <li key={item.id}>{item.name} <span aria-hidden="true">→</span> {currentTask.name}</li>)}</ul> : <small>Нет предшествующих задач.</small>}</div>
            <div className="chain-existing-group"><strong>Выполнить после этой задачи</strong>{after.length ? <ul>{after.map(item => <li key={item.id}>{currentTask.name} <span aria-hidden="true">→</span> {item.name}</li>)}</ul> : <small>Нет последующих доступных задач.</small>}</div>
            <small>Сохранённые связи отмечены галочкой и не добавляются повторно. Чтобы убрать связь, откройте «Изменить» у задачи, которая должна выполняться позже, и снимите галочку у предшествующей задачи.</small>
          </>}
        </section>
        <h3>Добавить новые связи</h3>
        <div className="link-mode-options" role="group" aria-label="Как связать задачи">
          {[['before','До текущей'],['after','После текущей'],['chain','Строгая цепочка']].map(([value,label]) => <button key={value} type="button" disabled={busy} className={linkMode === value ? '' : 'secondary'} aria-pressed={linkMode === value} onClick={() => changeMode(value)}>{label}</button>)}
        </div>
        <p>{linkMode === 'before' ? 'Все выбранные задачи должны быть выполнены до текущей. Их взаимный порядок не задаётся.' : linkMode === 'after' ? 'Сначала выполняется текущая задача. Остальные можно выполнять в любом допустимом порядке.' : 'Расставьте текущую и выбранные задачи по порядку. Каждая следующая будет зависеть от предыдущей.'} Существующие связи сохраняются. Недопустимые направления недоступны; при смене режима несовместимые пункты снимаются.</p>
        <label>Найти задачу<input type="search" value={search} disabled={busy} onChange={e => setSearch(e.target.value)} placeholder="Название задачи" /></label>
        <div className="box stack chain-picker">
          <div className="row heading"><strong>Доступные задачи</strong><button type="button" className="secondary" disabled={busy || !addable.length} onClick={addAll}>{search.trim() ? 'Добавить найденные' : 'Добавить все новые'}</button></div>
          <div className="choice-list recommendation-choices compact-choice-list" tabIndex={0} role="group" aria-label="Доступные задачи">
            <label className="check-option chain-saved"><input type="checkbox" checked disabled/><span className="record-name">{currentTask.name}</span><small>Текущая</small></label>
            {choices.map(item => {
              const unavailable = !existing.has(item.id) && !selected.includes(item.id) && !candidates.get(item.id);
              return <label key={item.id} className={'check-option' + (existing.has(item.id) ? ' chain-saved' : unavailable ? ' unavailable-choice' : '')}><input type="checkbox" checked={existing.has(item.id) || selected.includes(item.id)} disabled={busy || existing.has(item.id) || unavailable} onChange={e => {setSelected(e.target.checked ? candidates.get(item.id) : selected.filter(id => id !== item.id));setError('');}}/><span className="record-name" title={item.name}>{item.name}</span>{existing.has(item.id) ? <small>{beforeIds.has(item.id) ? 'Уже связана · до' : 'Уже связана · после'}</small> : unavailable ? <small>Создаст цикл</small> : <TaskStatus status={item.status}/>}</label>;
            })}
          </div>
          {!addable.length && <small>Нет новых задач для добавления по текущим условиям.</small>}
        </div>
        <div className="row heading"><strong>{linkMode === 'chain' ? 'Новая последовательность' : 'Выбрано новых задач'} ({linkMode === 'chain' ? selected.length : selected.length - 1})</strong><button type="button" className="secondary" disabled={busy || selected.length === 1} onClick={() => setSelected([task.id])}>Очистить выбор</button></div>
        {linkMode === 'chain' ? <ol className="chain-list compact-chain-list">{selected.map((id,i) => <li className="row" key={id}><span className="record-name"><strong>{i + 1}.</strong> {byId.get(id)?.name || 'Недоступная задача'} {id === task.id && <small>(текущая)</small>}</span><button type="button" className="secondary" aria-label="Переместить выше" disabled={busy || i === 0 || !validSelection(moved(i,-1))} onClick={() => move(i,-1)}>↑</button><button type="button" className="secondary" aria-label="Переместить ниже" disabled={busy || i === selected.length - 1 || !validSelection(moved(i,1))} onClick={() => move(i,1)}>↓</button><button type="button" className="secondary" aria-label="Исключить задачу" disabled={busy || id === task.id} onClick={() => setSelected(ids => ids.filter(item => item !== id))}>×</button></li>)}</ol> : <ul className="chain-list compact-chain-list">{selected.filter(id => id !== task.id).map(id => <li className="row" key={id}><span className="record-name">{byId.get(id)?.name || 'Недоступная задача'}</span><button type="button" className="secondary" disabled={busy} aria-label="Исключить задачу" onClick={() => setSelected(ids => ids.filter(item => item !== id))}>×</button></li>)}</ul>}
        {selected.length > 1 && <div className="chain-preview compact-chain-preview"><strong>{linkMode === 'chain' ? 'Будет добавлена цепочка:' : 'Будут добавлены независимые связи:'}</strong>{linkMode === 'chain' ? <p>{selected.map(id => byId.get(id)?.name || 'Недоступная задача').join(' → ')}</p> : <ul>{selected.filter(id => id !== task.id).map(id => <li key={id}>{linkMode === 'before' ? `${byId.get(id)?.name} → ${currentTask.name}` : `${currentTask.name} → ${byId.get(id)?.name}`}</li>)}</ul>}</div>}
      </>}
      {error && <p role="alert">{error}</p>}<div className="row"><button disabled={busy || loading || !snapshot || selected.length < 2 || !selectionValid}>{busy ? 'Сохраняю…' : 'Сохранить новые связи'}</button><button type="button" className="secondary" disabled={busy} onClick={onClose}>Закрыть</button></div>
    </form>
  </dialog>;
}

function ConfirmDialog({ title, message, onConfirm, onClose }) {
  const ref = useRef(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => { const dialog = ref.current; dialog.showModal(); return () => dialog.close(); }, []);
  return <dialog ref={ref} className="panel link-dialog" aria-labelledby="confirm-title" onCancel={event => { event.preventDefault(); if (!busy) onClose(); }}>
    <div className="stack"><h2 id="confirm-title">{title}</h2><p>{message}</p>{error && <p role="alert">{error}</p>}
    <div className="row"><button autoFocus className="secondary" disabled={busy} onClick={onClose}>Отмена</button><button className="danger-action" disabled={busy} onClick={async () => { setBusy(true); setError(''); try { await onConfirm(); onClose(); } catch (err) { setError(err.message); } finally { setBusy(false); } }}>{busy ? 'Удаляю…' : 'Удалить'}</button></div></div>
  </dialog>;
}

function TagManager({ onChanged, user }) {
  const [items, setItems] = useState(null);
  const [name, setName] = useState('');
  const [editing, setEditing] = useState(null);
  const [remove, setRemove] = useState(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const reload = useCallback(async () => setItems(await loadPersonalTags('VISIBLE')), []);
  useEffect(() => { reload().catch(err => setError(err.message)); }, [reload]);
  async function refreshAfterTagChange(message) {
    const results = await Promise.allSettled([reload(), onChanged()]);
    const failed = results.filter(result => result.status === 'rejected');
    if (failed.length) setError(message + ' Не удалось обновить данные: ' + failed.map(result => result.reason.message).join('; '));
  }
  async function submit(event) {
    event.preventDefault(); if (!name.trim() || busy) return;
    setBusy(true); setError('');
    try { await api(editing ? '/tags/' + editing.id : '/tags', editing ? 'PATCH' : 'POST', { name: name.trim() }); setEditing(null); setName(''); await refreshAfterTagChange('Тег сохранён.'); }
    catch (err) { setError(err.message); } finally { setBusy(false); }
  }
  return <section className="panel stack"><h1>Теги</h1><p>Создавайте свои теги. Переименовывать и удалять можно только принадлежащие вам теги.</p>
    <form className="row" onSubmit={submit}><label>{editing ? 'Новое название' : 'Название тега'}<input value={name} onChange={e => setName(e.target.value)} maxLength={50} required /></label><button disabled={busy}>{editing ? 'Сохранить' : 'Создать'}</button>{editing && <button type="button" className="secondary" onClick={() => {setEditing(null);setName('');}}>Отмена</button>}</form>
    {error && <div className="row"><p role="alert">{error}</p><button type="button" className="secondary" disabled={busy} onClick={() => {setError(''); refreshAfterTagChange('Повторная загрузка.');}}>Обновить данные</button></div>}{items === null ? (error ? null : <p role="status">Загрузка…</p>) : items.length ? <ul className="record-list">{items.map(item => <li className="row" key={item.id}><span className="record-name"><span className="tag">{item.name}</span></span>{isSystemTag(item) ? <SystemTagLabel tag={item}/> : !canManageTag(item,user) ? <small>Только просмотр</small> : <><button className="secondary" disabled={busy} onClick={() => {setEditing(item);setName(item.name);}}>Изменить</button><button className="danger-action" disabled={busy} onClick={() => setRemove(item)}>Удалить</button></>}</li>)}</ul> : <p>Тегов пока нет.</p>}
    {remove && <ConfirmDialog title="Удаление тега" message={'Удалить тег «' + remove.name + '» из справочника?'} onClose={() => setRemove(null)} onConfirm={async () => { await api('/tags/' + remove.id, 'DELETE'); setError(''); await refreshAfterTagChange('Тег удалён.'); }} />}
  </section>;
}

function downloadImportExample(format, admin) {
  const example = {...(admin ? {ownerUserId:1} : {}), name:'Подготовить отчёт', description:'Собрать результаты', priority:5, deadline:new Date(Date.now()+86400000).toISOString(), estimatedDurationMinutes:90};
  const csv = Object.keys(example).join(',') + '\n' + Object.values(example).map(value => '"' + String(value).replaceAll('"','""') + '"').join(',') + '\n';
  const url = URL.createObjectURL(new Blob([format === 'csv' ? csv : JSON.stringify([example],null,2)], {type:format === 'csv' ? 'text/csv;charset=utf-8' : 'application/json'}));
  const link = document.createElement('a'); link.href=url; link.download='taskflow-example.'+format; link.click(); setTimeout(() => URL.revokeObjectURL(url),1000);
}

function ImportTasks({ onImported, compact = false, admin = false }) {
  const [file,setFile] = useState(null);
  const [busy,setBusy] = useState(false);
  const [error,setError] = useState('');
  const inputRef = useRef(null);
  const dialogRef = useRef(null);
  useEffect(() => { if (!file) return; const dialog=dialogRef.current; dialog.showModal(); return () => dialog.close(); }, [file]);
  function select(event) {
    const chosen=event.target.files?.[0]; event.target.value=''; if (!chosen) return;
    setError('');
    if (!/\.(csv|json)$/i.test(chosen.name)) { setError('Поддерживаются только файлы CSV и JSON.'); return; }
    if (!chosen.size) {setError('Файл не должен быть пустым.');return;}
    setFile(chosen);
  }
  async function submit() {
    setBusy(true);setError('');
    try {const data=new FormData();data.append('file',file);await api(admin ? '/admin/tasks/import' : '/tasks/import','POST',data);setFile(null);try {await onImported();} catch(err){setError('Импорт выполнен, но обновить список не удалось: '+err.message);}}
    catch(err){setError(err.message);}finally{setBusy(false);}
  }
  return <div className={'import-control'+(compact?' compact':'')}><input ref={inputRef} type="file" accept=".csv,.json" onChange={select} hidden/><button type="button" className="secondary" disabled={busy} onClick={() => inputRef.current?.click()}>Загрузить CSV / JSON</button>
    {!file && error && <p role="alert">{error}</p>}
    {file && <dialog ref={dialogRef} className="panel link-dialog" aria-labelledby="import-title" onCancel={e=>{e.preventDefault();if(!busy)setFile(null);}}><div className="stack"><h2 id="import-title">Импорт задач</h2><p>Файл: <strong>{file.name}</strong></p><details className="import-format"><summary>Формат файла</summary><p>CSV: {admin ? 'ownerUserId, ' : ''}name, description, priority, deadline, estimatedDurationMinutes. JSON: массив объектов с этими полями. Даты — ISO 8601 с часовым поясом, длительность — целое число минут или пустое значение.</p>{admin && <p>ownerUserId — ID владельца из раздела «Пользователи».</p>}</details><div className="row"><button type="button" className="secondary" onClick={() => downloadImportExample('csv',admin)}>Пример CSV</button><button type="button" className="secondary" onClick={() => downloadImportExample('json',admin)}>Пример JSON</button></div>{error&&<p role="alert" className="import-error">{error}</p>}<div className="row"><button disabled={busy} onClick={submit}>{busy?'Загружаю…':'Импортировать'}</button><button className="secondary" disabled={busy} onClick={()=>setFile(null)}>Отмена</button></div></div></dialog>}
  </div>;
}

// Роли нужны для отображения карточек, но не заменяют проверку перед записью.
const memberCacheLifetime = 60_000;

function uncachedMemberIds(ids, cache, now = Date.now()) {
  return ids.filter(id => !cache.has(id) || now - cache.get(id) >= memberCacheLifetime);
}

async function readTaskMembers(ids, signal, onLoaded, onError) {
  let next = 0;
  async function worker() {
    while (!signal.aborted && next < ids.length) {
      const id = ids[next++];
      try {
        const members = await api('/tasks/' + id + '/members', 'GET', undefined, signal);
        if (!signal.aborted) onLoaded(id, members);
      } catch (err) {
        if (!signal.aborted && err.name !== 'AbortError') onError(id);
      }
    }
  }
  await Promise.all(Array.from({length: Math.min(4, ids.length)}, worker));
}

function Workspace({ user, onLogout, tab, onTabChange, routeTaskId, onTaskRoute }) {
  const adminUserId = user.role === 'ADMIN' ? user.id : null;
  const [tasks, setTasks] = useState([]);
  const [allTasks, setAllTasks] = useState([]);
  const [listReady, setListReady] = useState(false);
  const [assignableTags, setAssignableTags] = useState([]);
  const [visibleTags, setVisibleTags] = useState([]);
  const [tagsError, setTagsError] = useState('');
  const tagRequest = useRef(0);
  const [tagFilter, setTagFilter] = useState('');
  const [directory, setDirectory] = useState(null);
  const [knownMembers, setKnownMembers] = useState([]);
  useEffect(() => { if (user.role !== 'ADMIN') return; let active = true; api('/admin/users').then(items => { if (active) setDirectory(items); }).catch(err => { if (active) setError(err.message); }); return () => {active = false;}; }, [user.role]);
  const [details, setDetails] = useState(null);
  const detailRequest = useRef(0);
  const [detailError, setDetailError] = useState('');
  const [linkTask, setLinkTask] = useState(null);
  const [deleteTask, setDeleteTask] = useState(null);
  const [editor, setEditor] = useState(null);
  const [saveNotice, setSaveNotice] = useState(null);
  const [reopeningSavedTask, setReopeningSavedTask] = useState(false);
  const reopeningRequest = useRef(false);
  const [dataRevision, setDataRevision] = useState(0);
  const [syncError, setSyncError] = useState('');
  const [query, setQuery] = useState('');
  const [controlsOpen, setControlsOpen] = useState(false);
  const [listLoading, setListLoading] = useState(true);
  const [listLoadError, setListLoadError] = useState('');
  const loadController = useRef(null);
  const [status, setStatus] = useState('');
  const [priority, setPriority] = useState('');
  const [deadlineFrom, setDeadlineFrom] = useState('');
  const [deadlineTo, setDeadlineTo] = useState('');
  const [sort, setSort] = useState('');
  const [direction, setDirection] = useState('ASC');
  const [sortAlgorithm, setSortAlgorithm] = useState('MERGE');
  const [timings, setTimings] = useState(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [statusFeedback, setStatusFeedback] = useState(null);
  const [statusChanging, setStatusChanging] = useState(null);
  const statusRequest = useRef(false);
  const [importNotice, setImportNotice] = useState('');
  const [taskRoles, setTaskRoles] = useState({});
  const memberCache = useRef(new Map());
  const memberController = useRef(null);
  const [permissionFeedback, setPermissionFeedback] = useState(null);
  const [checkingPermission, setCheckingPermission] = useState(null);
  const requestNumber = useRef(0);
  const invalidDateRange = Boolean(deadlineFrom && deadlineTo && deadlineFrom > deadlineTo);

  const load = useCallback(async () => {
    loadController.current?.abort();
    const controller = new AbortController();
    loadController.current = controller;
    const request = ++requestNumber.current;
    setListLoading(true);
    setListLoadError('');
    setTimings(null);
    const params = new URLSearchParams();
    if (status) params.set('status', status);
    if (tagFilter) params.set('tagIds', tagFilter);
    if (priority !== '') params.set('priority', priority);
    if (!invalidDateRange) {
      if (deadlineFrom) params.set('deadlineFrom', deadlineBoundary(deadlineFrom, false));
      if (deadlineTo) params.set('deadlineTo', deadlineBoundary(deadlineTo, true));
    }
    const hasFilters = params.size > 0;
    let listLabel = hasFilters ? 'Фильтрация' : 'Обработка списка';
    if (serverSortFields.has(sort)) {
      params.set('sortBy', sort);
      params.set('direction', direction);
      listLabel = hasFilters ? 'Фильтрация и сортировка' : 'Сортировка';
    }
    const name = query.trim();
    const requests = [
      fetchTaskList('/tasks', controller.signal),
      params.size ? fetchTaskList(taskListPath(params, adminUserId, serverSortFields.has(sort) ? sortAlgorithm : null), controller.signal) : null,
      name ? fetchTaskList('/tasks/search?' + new URLSearchParams({ name }), controller.signal) : null,
    ];
    try {
      const [all, filtered, matches] = await Promise.all(requests);
      // При быстром вводе ответ на предыдущий запрос может прийти последним.
      if (request !== requestNumber.current) return;
      const list = filtered || all;
      const matchedIds = matches && new Set(matches.tasks.map(task => task.id));
      setAllTasks(all.tasks);
      setListReady(true);
      const visible = matchedIds ? list.tasks.filter(task => matchedIds.has(task.id)) : list.tasks;
      setTasks(sortClientTasks(visible, sort, direction));
      setTimings({ listLabel, list: list.executionTimeMs, search: matches?.executionTimeMs });
    } catch (err) {
      if (err.name !== 'AbortError' && request === requestNumber.current) {
        setListLoadError(err.message);
        throw err;
      }
    } finally { if (request === requestNumber.current) setListLoading(false); }
  }, [status, tagFilter, priority, deadlineFrom, deadlineTo, invalidDateRange, sort, direction, sortAlgorithm, query, adminUserId]);

  // После асинхронной записи используем текущие фильтры, а не значения при её начале.
  const latestLoad = useRef(load);
  useEffect(() => { latestLoad.current = load; }, [load]);

  // Теги для назначения и для фильтрации — разные серверные справочники.
  const reloadTags = useCallback(async () => {
    const request = ++tagRequest.current;
    try {
      const [assignable, visible] = await Promise.all([
        api('/tags?scope=ASSIGNABLE'),
        api('/tags?scope=VISIBLE'),
      ]);
      if (request !== tagRequest.current) return;
      setAssignableTags(assignable);
      setVisibleTags([...visible].sort((a, b) => a.name.localeCompare(b.name, 'ru') || a.id - b.id));
      // Сбросить фильтр только после успешной загрузки, если тег больше недоступен.
      setTagFilter(current => current && !visible.some(tag => String(tag.id) === current) ? '' : current);
      setTagsError('');
    } catch (err) {
      if (request !== tagRequest.current) return;
      setTagsError('Не удалось загрузить теги: ' + err.message);
      throw err;
    }
  }, []);

  useEffect(() => {
    reloadTags().catch(() => {}); // Ошибка отображается отдельно от списка задач.
    return () => { tagRequest.current += 1; };
  }, [reloadTags, tab]);
  useEffect(() => {
    setListLoading(true);
    const timer = setTimeout(() => { setError(''); load().catch(() => {}); }, query.trim() ? 250 : 0);
    return () => { clearTimeout(timer); loadController.current?.abort(); requestNumber.current += 1; };
  }, [load, query, tab]);

  useEffect(() => {
    if (!statusFeedback?.success) return undefined;
    const timeout = setTimeout(() => {
      setStatusFeedback(current => current === statusFeedback ? null : current);
    }, 3000);
    return () => clearTimeout(timeout);
  }, [statusFeedback]);

  // Сортировка не меняет набор ID, а скрытые карточки не требуют загрузки ролей.
  const visibleTaskIds = tab === 'tasks' && !routeTaskId && listReady && !listLoading && !listLoadError
    ? [...new Set(tasks.map(task => String(task.id)))].sort().join(',') : '';

  useEffect(() => {
    if (!visibleTaskIds) return undefined;
    const controller = new AbortController();
    memberController.current = controller;
    const ids = uncachedMemberIds(visibleTaskIds.split(','), memberCache.current);
    // Не используем просроченную роль для отключения действий на карточке.
    if (ids.length) setTaskRoles(current => {
      const updated = {...current};
      ids.forEach(id => delete updated[id]);
      return updated;
    });
    readTaskMembers(ids, controller.signal, (id, members) => {
      const role = members.find(member => member.userId === user.id)?.role;
      if (role) memberCache.current.set(id, Date.now());
      setTaskRoles(current => ({...current, [id]: role}));
      setKnownMembers(current => [...new Map([...current, ...members.map(member => ({id: member.userId, username: member.username}))].map(item => [item.id, item])).values()]);
    }, id => {
      // Не кешируем ошибки: следующий вход или действие может повторить запрос.
      memberCache.current.delete(id);
    });
    return () => controller.abort();
  }, [visibleTaskIds, user.id, dataRevision]);

  async function refreshImported() {
    setBusy(true); setImportNotice('Задачи успешно загружены.');
    try { await refreshAfterMutation('Импорт выполнен.'); }
    finally { setBusy(false); }
  }

  useEffect(() => {
    if (!routeTaskId) { detailRequest.current += 1; setDetails(null); setDetailError(''); return; }
    const request = ++detailRequest.current;
    const controller = new AbortController();
    setDetailError('');
    setDetails(null);
    api('/tasks/' + routeTaskId, 'GET', undefined, controller.signal).then(full => {
      if (request === detailRequest.current) setDetails(full);
    }).catch(err => {
      if (request === detailRequest.current && err.name !== 'AbortError') { setDetails(null); setDetailError(err.message); }
    });
    return () => { detailRequest.current += 1; controller.abort(); };
  }, [routeTaskId, dataRevision]);

  function closeDetails() {
    onTaskRoute(null);
    detailRequest.current += 1;
    setDetails(null);
    setDetailError('');
  }

  async function changeTaskStatus(task, nextStatus) {
    if (statusRequest.current || busy || checkingPermission !== null || task.status === nextStatus || !Object.hasOwn(statuses, nextStatus)) return;
    statusRequest.current = true;
    setStatusChanging(task.id);
    setStatusFeedback(null);
    try {
      const members = await api('/tasks/' + task.id + '/members');
      const role = members.find(member => member.userId === user.id)?.role;
      setTaskRoles(current => ({...current, [task.id]: role}));
      if (user.role !== 'ADMIN' && !['owner', 'editor'].includes(role)) throw new Error('Изменять статус может только владелец или редактор задачи.');
      // Сервер проверяет, можно ли завершить задачу с её текущими зависимостями.
      await updateTask(task.id, {status: nextStatus});
      const update = item => ({...item, status: item.id === task.id ? nextStatus : item.status,
        dependencies: (item.dependencies || []).map(dep => dep.id === task.id ? {...dep,status:nextStatus} : dep)});
      setTasks(rows => rows.map(update)); setAllTasks(rows => rows.map(update));
      setDetails(current => current ? update(current) : current);
      setStatusFeedback({id:task.id, message:'Статус сохранён.', success:true});
      await refreshAfterMutation('Статус сохранён.', false, false);
    } catch (err) { setStatusFeedback({id:task.id, message:err.message, error:true}); }
    finally { statusRequest.current = false; setStatusChanging(null); }
  }

  async function runCardAction(task, action) {
    if (busy || reopeningRequest.current || checkingPermission !== null || statusRequest.current) return;
    const knownRole = details?.id === task.id
      ? details.members.find(member => member.userId === user.id)?.role
      : taskRoles[task.id];
    setPermissionFeedback(null);

    function showRestriction(role) {
      if (user.role === 'ADMIN') return false;
      if (role === 'viewer') {
        setPermissionFeedback({ id: task.id, message: 'У тебя роль «Читатель». Эту задачу можно только просматривать.' });
        return true;
      }
      if (action === 'delete' && role === 'editor') {
        setPermissionFeedback({ id: task.id, message: 'Удалить задачу может только её владелец.' });
        return true;
      }
      return false;
    }

    if (showRestriction(knownRole)) return;
    setCheckingPermission(task.id);
    try {
      const full = action === 'edit' ? await api('/tasks/' + task.id) : null;
      const members = full?.members || await api('/tasks/' + task.id + '/members');
      const role = members.find(member => member.userId === user.id)?.role;
      setTaskRoles(current => ({ ...current, [task.id]: role }));
      if (showRestriction(role)) return;
      if (user.role !== 'ADMIN' && role !== 'owner' && role !== 'editor') {
        setPermissionFeedback({ id: task.id, message: 'Не удалось подтвердить права на изменение этой задачи.' });
        return;
      }
      if (action === 'edit') {
        // При повторном редактировании не показываем результат прошлой операции.
        setStatusFeedback(current => current?.id === task.id ? null : current);
      }
      if (action === 'edit') setEditor({ task: full });
      if (action === 'link') setLinkTask(task);
      if (action === 'delete') setDeleteTask(task);
    } catch (err) {
      setPermissionFeedback({ id: task.id, message: err.message });
    } finally { setCheckingPermission(null); }
  }

  // Единая точка обновления после записи: список, раскрытые описания,
  // подробности задачи, роли, рекомендации и статистика.
  // Ошибка чтения не должна выглядеть как ошибка записи на сервер.
  async function refreshData({ tags = true, roles = true } = {}) {
    // Ответ, запущенный до изменения, больше не должен обновлять список.
    loadController.current?.abort();
    requestNumber.current += 1;
    // Состав участников может измениться при сохранении задачи. Сбрасываем
    // кеш после таких операций, но не после изменения статуса или связей.
    if (roles) {
      memberController.current?.abort();
      memberCache.current.clear();
      setTaskRoles({});
    }
    setListLoading(true);
    setDataRevision(n => n + 1);
    const problems = [];
    if (tags) {
      try { await reloadTags(); } catch (err) { problems.push('Обновление тегов: ' + err.message); }
    }
    try { await latestLoad.current(); } catch (err) { problems.push('Обновление списка: ' + err.message); }
    return problems;
  }

  async function refreshAfterMutation(message, tags = true, roles = true) {
    setSyncError('');
    const problems = await refreshData({tags, roles});
    if (problems.length) setSyncError(message + ' Не удалось обновить данные: ' + problems.join('; '));
  }

  async function refreshAfterLink() {
    setLinkTask(null);
    await refreshAfterMutation('Связи сохранены.', false, false);
  }

  async function refreshAfterSave() {
    setSyncError('');
    return refreshData();
  }

  async function reopenSavedTask() {
    if (!saveNotice?.id || reopeningRequest.current || editor) return;
    const id = saveNotice.id;
    reopeningRequest.current = true;
    setReopeningSavedTask(true);
    try {
      // Повторно читаем серверное состояние, а не воспроизводим старый запрос создания.
      const [full] = await Promise.all([api('/tasks/' + id), latestLoad.current(), reloadTags()]);
      const role = full.members?.find(member => member.userId === user.id)?.role;
      if (user.role !== 'ADMIN' && !['owner', 'editor'].includes(role)) throw new Error('Нет прав редактировать эту задачу.');
      setTaskRoles(current => ({...current, [id]: role}));
      setEditor({task: full});
    } catch (err) {
      setSaveNotice(current => current?.id === id ? {...current, reopenError: err.message} : current);
    } finally { reopeningRequest.current = false; setReopeningSavedTask(false); }
  }

  async function save(values, { selectedTags, newTags, newMembers, dependencies, successors, initialBefore, initialAfter, orderedBefore, orderedAfter, memberChanges }) {
    setError('');
    const { status: nextStatus, ...baseValues } = values;
    let saved = editor.task;
    const creating = !saved;
    // Временный ID 0 используется только для проверки графа до создания задачи.
    const anchor = saved?.id ?? 0;
    const desiredEdges = relativeEdges(anchor, dependencies, successors, orderedBefore, orderedAfter);
    const removedEdges = relativeRemovals(anchor, initialBefore, initialAfter, dependencies, successors);
    let dependencyPlan = { additions: [], removals: [] };
    if (desiredEdges.length || removedEdges.length) {
      const list = await fetchTaskList('/tasks');
      const current = saved ? await api('/tasks/' + anchor) : {id: anchor, dependencies: []};
      dependencyPlan = planDependencyChanges([...list.tasks, current], desiredEdges, removedEdges);
      await checkDependencyPermissions(dependencyPlan, user, saved ? null : anchor);
    }
    try {
      if (saved) {
        if (Object.keys(baseValues).length) await updateTask(saved.id, baseValues);
      } else {
        saved = await api('/tasks', 'POST', baseValues);
        if (!Number.isSafeInteger(saved?.id) || saved.id < 1) throw new Error('Сервер не вернул идентификатор созданной задачи.');
      }
    } catch (err) {
      // При явном отказе запрос можно исправить в форме. При потере ответа
      // результат записи неизвестен: не предлагаем отправить POST повторно.
      if (err.status >= 400 && err.status < 500 && err.status !== 408) throw err;
      const id = creating ? null : saved.id;
      const refreshProblems = await refreshAfterSave();
      setSaveNotice({id, title: creating ? 'Не удалось подтвердить создание задачи «' + baseValues.name + '».' : 'Не удалось подтвердить изменение задачи «' + saved.name + '».',
        problems: [err.message], refreshProblems, uncertain: true});
      setEditor(null);
      return;
    }

    const problems = [];
    const attempt = async (label, action) => {
      try { return {ok: true, value: await action()}; }
      catch (err) { problems.push(label + ': ' + err.message); return {ok: false}; }
    };
    const base = '/tasks/' + saved.id;
    const oldTags = new Set((saved.tags || []).map(tag => tag.id));
    const desired = new Set(selectedTags);
    const tagNames = new Map([...assignableTags, ...(saved.tags || [])].map(tag => [tag.id, tag.name]));
    const tagLabel = id => tagNames.has(id) ? '«' + tagNames.get(id) + '»' : '(ID ' + id + ')';
    for (const name of newTags) {
      const result = await attempt('Создание тега «' + name + '»', () => api('/tags', 'POST', { name }));
      if (result.ok && result.value?.id != null) { desired.add(result.value.id); tagNames.set(result.value.id, name); }
      else if (result.ok) problems.push('Не удалось получить ID тега «' + name + '».');
    }
    for (const id of oldTags) if (!desired.has(id)) await attempt('Удаление тега ' + tagLabel(id) + ' из задачи', () => api(base + '/tags/' + id, 'DELETE'));
    for (const id of desired) if (!oldTags.has(id)) await attempt('Добавление тега ' + tagLabel(id) + ' к задаче', () => api(base + '/tags/' + id, 'POST'));
    const links = await attempt('Сохранение связей', () => writeDependencyChanges(dependencyPlan, anchor, saved.id));
    for (const [id, role] of Object.entries(memberChanges || {})) {
      const member = (saved.members || []).find(item => String(item.userId) === id);
      await attempt((role === null ? 'Удаление участника ' : 'Изменение роли участника ') + (member?.username || id), () => role === null ? api(base + '/members/' + id, 'DELETE') : api(base + '/members/' + id, 'PATCH', { role }));
    }
    for (const member of newMembers) await attempt('Добавление участника ' + (member.username || member.userId), () => api(base + '/members', 'POST', { userId: member.userId, role: member.role }));
    if (nextStatus && nextStatus !== saved.status) {
      if (nextStatus === 'completed' && !links.ok) problems.push('Статус не изменён: сначала проверьте несохранённые связи.');
      else {
        const result = await attempt('Изменение статуса', () => updateTask(saved.id, { status: nextStatus }));
        if (result.ok) setStatusFeedback({ id: saved.id, message: 'Статус сохранён.', success: true });
      }
    }
    const refreshProblems = await refreshAfterSave();
    setSaveNotice(problems.length || refreshProblems.length ? {
      id: saved.id,
      title: 'Задача «' + (baseValues.name || saved.name) + '» ' + (creating ? 'создана.' : 'сохранена.'),
      problems, refreshProblems
    } : null);
    setEditor(null);
  }

  const assignableIds = new Set(assignableTags.map(tag => tag.id));
  const filterAssignableTags = visibleTags.filter(tag => assignableIds.has(tag.id));
  const filterSharedTags = visibleTags.filter(tag => !assignableIds.has(tag.id));
  return <main className="workspace stack">
    <header className="row heading"><strong>Taskflow</strong><span>{user.username}</span><button className="secondary" onClick={onLogout}>Выйти</button></header>
    {(allTasks.length > 0 || tab !== 'tasks') && <nav aria-label="Разделы" className="row">{Object.entries({ tasks: 'Задачи', plan: 'Рекомендуемый порядок', top: 'Высший приоритет', stats: 'Статистика', tags: 'Теги' }).map(([key, title]) =>
      <button key={key} aria-pressed={tab === key} className={tab === key ? '' : 'secondary'} onClick={() => onTabChange(key)}>{title}</button>)}</nav>}
    {error && !details && <p role="alert">{error}</p>}
    {syncError && <section className="panel stack" role="alert"><p>{syncError}</p><div className="row"><button type="button" className="secondary" onClick={() => refreshAfterMutation('Повторная загрузка.')}>Обновить данные</button><button type="button" className="secondary" onClick={() => setSyncError('')}>Закрыть</button></div></section>}
    {saveNotice && <section className="panel stack" role="alert">
      <strong>{saveNotice.title}</strong>
      {saveNotice.uncertain ? <p>{saveNotice.id ? 'Проверьте фактическое состояние задачи перед повторным изменением.' : 'Проверьте список задач и поиск перед повторным созданием, чтобы не получить дубликат.'}</p> : saveNotice.problems.length > 0 && <p>Основные данные сохранены. Некоторые дополнительные операции не подтверждены:</p>}
      {saveNotice.problems.length > 0 && <ul>{saveNotice.problems.map((problem, index) => <li key={index}>{problem}</li>)}</ul>}
      {saveNotice.refreshProblems.length > 0 && <><p>Не удалось обновить данные на экране:</p><ul>{saveNotice.refreshProblems.map((problem, index) => <li key={index}>{problem}</li>)}</ul></>}
      {saveNotice.reopenError && <p>Не удалось открыть задачу: {saveNotice.reopenError}</p>}
      <div className="row">
        {saveNotice.id != null && tab === 'tasks' && !routeTaskId && <button type="button" className="secondary" disabled={reopeningSavedTask || busy || !!editor || checkingPermission !== null || statusChanging !== null} onClick={reopenSavedTask}>{reopeningSavedTask ? 'Загружаю…' : 'Открыть задачу для проверки'}</button>}
        <button type="button" className="secondary" disabled={reopeningSavedTask} onClick={async () => {
          const notice = saveNotice;
          setReopeningSavedTask(true);
          try { const refreshProblems = await refreshAfterSave(); setSaveNotice(current => current === notice ? {...current, refreshProblems} : current); }
          finally { setReopeningSavedTask(false); }
        }}>Обновить данные</button>
        <button type="button" className="secondary" disabled={reopeningSavedTask} onClick={() => setSaveNotice(null)}>Закрыть</button>
      </div>
    </section>}
    {tagsError && tab === 'tasks' && !routeTaskId && <div className="row"><p role="alert">{tagsError}</p><button type="button" className="secondary" onClick={() => reloadTags().catch(() => {})}>Повторить загрузку тегов</button></div>}
    {statusFeedback && (tab !== 'tasks' || routeTaskId || !tasks.some(task => task.id === statusFeedback.id)) && <p className="status-feedback" role={statusFeedback.error ? 'alert' : 'status'}>{statusFeedback.message}</p>}
    {importNotice && <div className="row import-notice" role="status"><span>{importNotice}</span><button type="button" className="secondary" onClick={() => setImportNotice('')}>Закрыть</button></div>}
    {routeTaskId ? (details ? <TaskDetails task={details} onClose={closeDetails} onStatusChange={changeTaskStatus} statusBusy={statusChanging !== null || busy} readOnly={user.role !== 'ADMIN' && !['owner','editor'].includes(details.members.find(member => member.userId === user.id)?.role)}/> : <section className="panel stack"><p role={detailError ? 'alert' : 'status'}>{detailError || 'Загружаю задачу…'}</p>{detailError && <button className="secondary" onClick={() => setDataRevision(n => n + 1)}>Повторить загрузку</button>}<button className="secondary" onClick={closeDetails}>К списку задач</button></section>) : tab === 'tags' ? <TagManager user={user} onChanged={() => refreshAfterMutation('Теги сохранены.', true, false)} /> : tab !== 'tasks' ? <Insights key={tab} tab={tab} adminUserId={adminUserId} allTasks={allTasks} listReady={listReady && !listLoading && !listLoadError} listError={listLoadError} dataRevision={dataRevision} onReloadList={() => latestLoad.current().catch(() => {})}/> : <>
      {!listReady ? (listLoadError || error ? <section className="panel stack"><p role="alert">{listLoadError || error}</p><button className="secondary" onClick={() => load().catch(() => {})}>Повторить загрузку</button></section> : <p role="status">Загружаю задачи…</p>) : !allTasks.length && !listLoadError ? <section className="panel empty-tasks">
        <svg className="empty-icon" viewBox="0 0 80 80" aria-hidden="true"><rect x="16" y="12" width="48" height="60" rx="8" fill="none" stroke="currentColor" strokeWidth="3"/><rect x="29" y="7" width="22" height="12" rx="4" fill="currentColor"/><path d="M25 33h6m6 0h18M25 45h6m6 0h18M25 57h6m6 0h18" stroke="currentColor" strokeWidth="3" strokeLinecap="round"/><circle cx="63" cy="62" r="12" fill="currentColor"/><path d="M57 62h12m-6-6v12" stroke="white" strokeWidth="2"/></svg>
        <h1>У вас пока нет задач</h1><p>Создайте свою первую задачу или загрузите существующие задачи из файла, чтобы начать работу.</p>
        <div className="row empty-actions"><button disabled={reopeningSavedTask} onClick={() => setEditor({ task: null })}>+ Добавить задачу</button><ImportTasks onImported={refreshImported} /></div>
      </section> : <section className="panel task-tools" aria-labelledby="tasks-heading">
        <div className="row heading task-tools-header">
          <h1 id="tasks-heading">Задачи</h1>
          <div className="row task-tools-actions">
            <ImportTasks onImported={refreshImported} compact />
            <button type="button" disabled={reopeningSavedTask} onClick={() => setEditor({ task: null })}>+ Новая задача</button>
          </div>
        </div>
        <section className="task-search" aria-labelledby="search-heading">
            <h2 id="search-heading">Поиск задач</h2>
            <div className="task-search-field"><svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round"><circle cx="10.8" cy="10.8" r="6.8"/><path d="m16 16 4.5 4.5"/></svg>
            <input type="search" aria-label="Поиск по названию" placeholder="Введите название задачи…"
              value={query} onChange={event => { if (event.target.value === query) return; loadController.current?.abort(); requestNumber.current += 1; setListLoading(true); setQuery(event.target.value); }} /></div>
            <div className="task-search-info"><small>{listLoading ? 'Поиск и загрузка…' : listLoadError ? 'Не удалось обновить результаты' : `Найдено: ${tasks.length} из ${allTasks.length}`}</small></div>
          </section>
        <section className="task-tools-disclosure">
          <button type="button" className="secondary task-controls-toggle" aria-expanded={controlsOpen} aria-controls="task-tools-controls" onClick={() => setControlsOpen(value => !value)}>
            <span className="controls-label">Фильтры и сортировка</span>
            {(status || priority !== '' || deadlineFrom || deadlineTo || tagFilter || sort) && <small>Настройки применены</small>}
            <svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><path d="m6 9 6 6 6-6"/></svg>
          </button>
          <div id="task-tools-controls" hidden={!controlsOpen}>
        <div className="task-tools-grid task-tools-controls">
          <section className="task-tool" aria-labelledby="filters-heading">
            <h2 id="filters-heading">Фильтры</h2>
            <div className="task-filter-grid">
              <label>Статус
                <select value={status} onChange={event => setStatus(event.target.value)}>
                  <option value="">Все статусы</option>
                  {Object.entries(statuses).map(([key, title]) => <option key={key} value={key}>{title}</option>)}
                </select>
              </label>
              <label>Приоритет
                <select value={priority} onChange={event => setPriority(event.target.value)}>
                  <option value="">Все приоритеты</option>
                  {Array.from({ length: 11 }, (_, n) => <option key={n} value={n}>{n}</option>)}
                </select>
              </label>
              <label>Тег<select value={tagFilter} onChange={event => setTagFilter(event.target.value)}>
                <option value="">Все теги</option>
                {tagFilter && !visibleTags.some(tag => String(tag.id) === tagFilter) && <option value={tagFilter}>Выбранный тег (недоступен)</option>}
                {filterAssignableTags.length > 0 && <optgroup label="Доступные для назначения">{filterAssignableTags.map(tag => <option key={tag.id} value={tag.id}>{tag.name}</option>)}</optgroup>}
                {filterSharedTags.length > 0 && <optgroup label="Теги совместных задач">{filterSharedTags.map(tag => <option key={tag.id} value={tag.id}>{tag.name}</option>)}</optgroup>}
              </select></label>
              <label>Срок от<input type="date" value={deadlineFrom} onChange={event => setDeadlineFrom(event.target.value)} /></label>
              <label>Срок до<input type="date" value={deadlineTo} onChange={event => setDeadlineTo(event.target.value)} /></label>
            </div>
            {(status || priority !== '' || deadlineFrom || deadlineTo || tagFilter) && <button type="button" className="secondary task-filter-reset"
              onClick={() => { setStatus(''); setPriority(''); setDeadlineFrom(''); setDeadlineTo(''); setTagFilter(''); }}>Сбросить фильтры</button>}
            {invalidDateRange && <p role="alert">Начальная дата позже конечной. Фильтр по сроку пока не применяется.</p>}
          </section>
          <section className="task-tool" aria-labelledby="sort-heading">
            <h2 id="sort-heading">Сортировка</h2>
            <label>Сортировать по<select aria-label="Поле сортировки" value={sort} onChange={event => setSort(event.target.value)}>
              <option value="">Без сортировки</option>
              <option value="PRIORITY">По приоритету</option>
              <option value="DEADLINE">По сроку</option>
              <option value="NAME">По названию</option>
              <option value="CREATED_AT">По дате создания</option>
              <option value="TAGS">По тегам</option>
            </select></label>
            {sort && <label>Направление<select value={direction} onChange={event => setDirection(event.target.value)}><option value="ASC">По возрастанию</option><option value="DESC">По убыванию</option></select></label>}
            {serverSortFields.has(sort) && adminUserId != null && <label>Алгоритм
              <select value={sortAlgorithm} onChange={event => setSortAlgorithm(event.target.value)}>
                {['MERGE', 'QUICK', 'INSERTION'].map(key => <option key={key} value={key}>{algorithms[key]}</option>)}
              </select>
            </label>}
          </section>
        </div>
          </div>
        </section>
        {adminUserId != null && (Number.isFinite(timings?.list) || Number.isFinite(timings?.search)) && <div className="row">
          <ExecutionTime label={timings.listLabel} value={timings.list} />
          <ExecutionTime label="Поиск по названию (КМП)" value={timings.search} />
        </div>}
      </section>}
      {editor && <TaskForm key={editor.task?.id || 'new'} task={editor.task} tags={assignableTags} directory={user.role === 'ADMIN' ? directory : knownMembers} user={user} allTasks={allTasks} onSave={save} onCancel={() => setEditor(null)} />}
      {listReady && !listLoading && listLoadError && <section className="panel stack"><p role="alert">Не удалось загрузить список задач: {listLoadError}</p><button type="button" className="secondary" onClick={() => load().catch(() => {})}>Повторить загрузку</button></section>}
      {listReady && !listLoading && !listLoadError && allTasks.length > 0 && !tasks.length && <p className="panel">По выбранным условиям задачи не найдены.</p>}
      <div className="task-results stack" aria-busy={listLoading}>
      {(listLoadError ? [] : tasks).map(task => {
        const expanded = details?.id === task.id;
        const role = expanded ? details.members.find(member => member.userId === user.id)?.role : taskRoles[task.id];
        return <article className="panel stack task-card" key={task.id}>
          <TaskLinkDisclosure task={task} allTasks={allTasks}>
            <div className="row task-card-heading">
              <h2 className="task-name">{task.name}</h2>
              {roleLabels[role] && <span className="task-role">Твоя роль: {roleLabels[role]}</span>}
            </div>
          </TaskLinkDisclosure>
          <div className="row task-card-meta">
            <TaskStatusPicker task={task} onChange={changeTaskStatus} disabled={busy || statusChanging !== null || checkingPermission !== null} readOnly={user.role !== 'ADMIN' && role === 'viewer'}/>
            <span className="task-role">Приоритет {task.priority}</span><DurationLabel task={task}/>
            <span>{task.deadline ? 'Срок: ' + new Date(task.deadline).toLocaleString('ru-RU') : 'Без срока'}</span>
            {statusFeedback?.id === task.id && <p role={statusFeedback.error ? 'alert' : 'status'} className="status-feedback">
              {statusFeedback.message}
            </p>}
          </div>

          {task.tags.length > 0 && <div className="row task-card-tags">{task.tags.map(tag => <span className="tag" key={tag.id}>{tag.name}</span>)}</div>}
          <TaskDescription taskId={task.id} revision={dataRevision}>
            {(user.role === 'ADMIN' || role !== 'viewer') && <><button type="button" className="secondary link-action" disabled={busy || checkingPermission !== null}
              onClick={() => runCardAction(task, 'link')}>↗ Связать</button>
            <button type="button" className="secondary" disabled={busy || checkingPermission !== null}
              onClick={() => runCardAction(task, 'edit')}>✎ Изменить</button></>}
            <button type="button" className="danger-action" disabled={busy || checkingPermission !== null || (user.role !== 'ADMIN' && (role === 'viewer' || role === 'editor'))}
              title={user.role !== 'ADMIN' && (role === 'viewer' || role === 'editor') ? 'Удалить задачу может только владелец' : undefined}
              onClick={() => runCardAction(task, 'delete')}>Удалить</button>
          </TaskDescription>
          {user.role !== 'ADMIN' && (role === 'viewer' || role === 'editor') && <small className="task-action-hint">Удалить задачу может только её владелец.</small>}
          {checkingPermission === task.id && <p role="status">Проверяю права…</p>}
          {permissionFeedback?.id === task.id && <p role="alert">{permissionFeedback.message}</p>}
        </article>;
      })}</div>
    </>}
    {deleteTask && <ConfirmDialog title="Удаление задачи" message={'Удалить задачу «' + deleteTask.name + '»? Это действие нельзя отменить.'} onClose={() => setDeleteTask(null)} onConfirm={async () => { await api('/tasks/' + deleteTask.id, 'DELETE'); if (String(routeTaskId) === String(deleteTask.id)) closeDetails(); await refreshAfterMutation('Задача удалена.'); }} />}
    {linkTask && <LinkDialog task={linkTask} allTasks={allTasks} user={user}
      onClose={() => { setLinkTask(null); refreshAfterMutation('Окно связывания закрыто.', false, false); }} onLinked={refreshAfterLink} />}
  </main>;
}

export default function App() {
  const [user, setUser] = useState(null);
  const [ready, setReady] = useState(false);
  const [error, setError] = useState('');
  const [pathname, setPathname] = useState(() => window.location.pathname);

  const navigate = useCallback((path, replace = false) => {
    if (window.location.pathname !== path) {
      if (replace) window.history.replaceState(null, '', path);
      else window.history.pushState(null, '', path);
    }
    setPathname(path);
  }, []);

  useEffect(() => {
    const readPath = () => setPathname(window.location.pathname);
    window.addEventListener('popstate', readPath);
    return () => window.removeEventListener('popstate', readPath);
  }, []);

  const page = resolvePage(pathname, Boolean(user));
  useEffect(() => {
    if (ready && pathname !== page) navigate(page, true);
  }, [ready, pathname, page, navigate]);

  useEffect(() => {
    api('/auth/me').then(setUser).catch(err => {
      if (err.status !== 401) setError(err.message);
    }).finally(() => setReady(true));
  }, []);
  useEffect(() => {
    const expired = () => { setUser(null); navigate('/login', true); };
    window.addEventListener('session-expired', expired);
    return () => window.removeEventListener('session-expired', expired);
  }, [navigate]);
  async function logout() {
    try { await api('/auth/logout', 'POST'); setUser(null); navigate('/login', true); }
    catch (err) {
      if (err.status === 401) { setUser(null); navigate('/login', true); }
      else setError(err.message);
    }
  }
  if (!ready) return <p className="workspace">Проверяю вход…</p>;
  return <>{error && <div className="workspace"><p role="alert">{error}</p></div>}
    {user
      ? <Workspace key={user.id} user={user} onLogout={logout}
          tab={Object.keys(workspacePaths).find(key => workspacePaths[key] === page) || 'tasks'}
          routeTaskId={page.match(/^\/app\/tasks\/([1-9]\d*)$/)?.[1]}
          onTaskRoute={id => navigate(id ? workspacePaths.tasks + '/' + id : workspacePaths.tasks)}
          onTabChange={key => navigate(workspacePaths[key])} />
      : <Auth register={page === '/register'}
          onSwitch={(register, replace) => navigate(register ? '/register' : '/login', replace)}
          onLogin={account => { setError(''); setUser(account); }} />}
  </>;
}
