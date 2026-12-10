import { useCallback, useEffect, useRef, useState } from 'react';
import './App.css';

// Серверные запросы, маршруты и вспомогательные функции задач.
// Запросы идут через локальный прокси. Cookie позволяет серверу узнать пользователя.
async function api(path, method = 'GET', data, signal) {
  const isFile = data instanceof FormData;
  let response;
  try {
    response = await fetch('/api' + path, {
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
  let result = null;
  if (raw && json) {
    try { result = JSON.parse(raw); } catch {
      const error = new Error('Сервер вернул некорректный ответ.');
      error.status = response.status; throw error;
    }
  }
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
  tasks: '/tasks',
  plan: '/recommended',
  top: '/top-priority',
  stats: '/statistics',
  tags: '/tags',
};
const adminPaths = {admin:'/admin',adminUsers:'/admin/users',adminTasks:'/admin/tasks',adminTags:'/admin/tags',adminStats:'/admin/statistics',adminAlgorithms:'/admin/algorithms'};
const adminTitles = {admin:'Обзор',adminUsers:'Пользователи',adminTasks:'Все задачи',adminTags:'Все теги',adminStats:'Общая статистика',adminAlgorithms:'Алгоритмы'};
function adminPageKey(path) {
  return Object.keys(adminPaths).find(key=>adminPaths[key]===path) || (/^\/admin\/tasks\/[1-9]\d*$/.test(path)?'adminTasks':null);
}
function AdminNavigation({ tab, onTabChange }) {
  return <nav className="row admin-nav" aria-label="Администрирование"><button type="button" className="secondary" onClick={()=>onTabChange('tasks')}>← Мои задачи</button>{Object.entries(adminTitles).map(([key,title])=><button type="button" key={key} aria-pressed={tab===key} className={tab===key?'':'secondary'} onClick={()=>onTabChange(key)}>{title}</button>)}</nav>;
}


function resolvePage(path, user) {
  if (user) {
    if (path.startsWith('/app/')) path = path.slice(4);
    if (path === '/admin/top-priority') return workspacePaths.top;
    if (adminPageKey(path)) return user.role === 'ADMIN' ? path : workspacePaths.tasks;
    return Object.values(workspacePaths).includes(path) || /^\/tasks\/[1-9]\d*$/.test(path) ? path : workspacePaths.tasks;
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
    adminParams.append('userIds', String(adminUserId));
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
    if (register && !/^(?=.*[a-z])(?=.*[A-Z])(?=.*[0-9])(?=.*[^A-Za-z0-9])[\x21-\x7E]{8,32}$/.test(credentials.password)) {
      setError('Пароль должен содержать 8–32 символа: большую и маленькую английские буквы, цифру и специальный символ. Без пробелов.'); return;
    }
    setBusy(true);
    let registered = false;
    try {
      // Регистрация создаёт учётную запись. Сессию открывает отдельный запрос входа.
      if (register) {
        const account = await api('/auth/register', 'POST', credentials);
        registered = true;
        if (!account?.id || !account.username) throw new Error('Сервер не вернул данные созданного аккаунта.');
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
  const usernameRules = register ? { required: true, maxLength: 50, pattern: '[A-Za-z0-9._\\-]+' } : {};
  const passwordRules = register ? { required: true, minLength: 8, maxLength: 32 } : {};

  return <main className="auth"><form className="panel stack" onSubmit={submit} noValidate={!register}>
    <h1 className="taskflow-brand"><BrandLogo />Taskflow</h1>
    <h2>{register ? 'Регистрация' : 'Вход'}</h2>
    <label>Логин<input name="username" autoComplete="username" {...usernameRules} /></label>
    <label>Пароль<input name="password" type="password" autoComplete={register ? 'new-password' : 'current-password'} {...passwordRules} aria-describedby={register ? 'registration-password-hint' : undefined} />
      {register && <small id="registration-password-hint">8–32 символа: заглавная и строчная английские буквы, цифра и спецсимвол; без пробелов.</small>}
    </label>
    {error && <p role="alert">{error}</p>}
    <button disabled={busy}>{register ? 'Создать аккаунт и войти' : 'Войти'}</button>
    <button disabled={busy} type="button" className="secondary" onClick={() => { setError(''); onSwitch(!register); }}>
      {register ? 'Уже есть аккаунт' : 'Зарегистрироваться'}
    </button>
  </form></main>;
}

function HelpTip({ text }) {
  const [position,setPosition] = useState(null);
  function show(event) {
    const rect=event.currentTarget.getBoundingClientRect();
    const width=Math.min(300,window.innerWidth-24);
    setPosition({left:Math.max(12,Math.min(rect.right-width,window.innerWidth-width-12)),top:rect.bottom+8,width});
  }
  useEffect(()=>{
    if(!position)return;
    const close=()=>setPosition(null);
    window.addEventListener('resize',close); window.addEventListener('scroll',close,true);
    return ()=>{window.removeEventListener('resize',close);window.removeEventListener('scroll',close,true);};
  },[position]);
  return <span className="help-tip"><button type="button" className="help-icon secondary" aria-label={text} aria-expanded={Boolean(position)} onMouseEnter={show} onFocus={e=>{if(e.currentTarget.matches(':focus-visible'))show(e);}} onMouseLeave={()=>setPosition(null)} onBlur={()=>setPosition(null)} onClick={show} onKeyDown={e=>{if(e.key==='Escape'){e.stopPropagation();setPosition(null);}}}>?</button>{position&&<span className="help-bubble fixed-help" style={{left:position.left,top:Math.max(8,Math.min(position.top,window.innerHeight-180)),width:position.width}} role="tooltip">{text}</span>}</span>;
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
    <div className="dependency-heading"><h3>{title} <HelpTip text={help}/> <small>{selected.length}</small></h3></div>
    <input type="search" aria-label={'Поиск: '+title} onKeyDown={event=>{if(event.key==='Enter')event.preventDefault();}} value={search} onChange={event => setSearch(event.target.value)} placeholder="Найти задачу"/>
    {shown.length ? <div className="choice-list compact-choice-list" tabIndex={0} role="group" aria-label={title}>{shown.map(item => {
      const checked = selected.includes(item.id), opposite = otherSelected.includes(item.id), next = candidates.get(item.id);
      const unavailable = checked ? valid(selected) && !valid(selected.filter(id=>id!==item.id)) : (opposite || !next);
      return <label className={'check-option' + (unavailable ? ' unavailable-choice' : '')} key={item.id}>
        <input type="checkbox" checked={checked} disabled={unavailable} onChange={event => onChange(event.target.checked ? next : selected.filter(id => id !== item.id))}/>
        <span className="record-name" title={item.name}>{item.name}</span>
        {unavailable && <small title={opposite ? 'Уже выбрана в другом направлении' : 'Недопустимая связь: возможен цикл или нет прав'}>{opposite ? 'Другое направление' : 'Недоступна'}</small>}
      </label>;
    })}</div> : <small>Нет задач по текущим условиям.</small>}
    {selected.length > 1 && <>
      <label className="check-option dependency-order-toggle" title={ordered||orderOption?'Каждая следующая задача зависит от предыдущей':'Текущие связи или права не позволяют задать строгий порядок'}><input type="checkbox" checked={ordered} disabled={!ordered && !orderOption} onChange={event => { if (event.target.checked && orderOption) onChange(orderOption); onOrdered(event.target.checked); }}/>Строгий порядок</label>
      {ordered ? <><ol className="chain-list compact-chain-list">{selected.map((id,i) => <li className="row" key={id}><span className="record-name">{i+1}. {names.get(id) || 'Недоступная задача'}</span><button type="button" className="secondary" disabled={i === 0 || !valid(moved(i,-1))} aria-label="Переместить выше" onClick={() => move(i,-1)}>↑</button><button type="button" className="secondary" disabled={i === selected.length - 1 || !valid(moved(i,1))} aria-label="Переместить ниже" onClick={() => move(i,1)}>↓</button></li>)}</ol></> : <small className="sr-only">{orderOption ? 'Порядок свободный.' : 'Строгий порядок недоступен.'}</small>}
    </>}
  </section>;
}

// Владелец системного тега отсутствует по серверному контракту.
function isSystemTag(tag) { return tag.ownerUserId === null; }
function canManageTag(tag, user) { return tag.ownerUserId === user.id; }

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

function TaskForm({ task, onSave, onCancel, tags = [], directory, user, allTasks = [], adminCreate = false, initialOwnerId }) {
  const dialog = useRef(null);
  const saving = useRef(false);
  const tagsSection = useRef(null);
  const dependenciesSection = useRef(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  const canManageMembers = !task || user.role === 'ADMIN' || (task.members || []).some(member => member.userId === user.id && member.role === 'owner');
  const [newMembers, setNewMembers] = useState([]);
  const [memberChanges, setMemberChanges] = useState({});
  const [ownerId, setOwnerId] = useState(()=>directory?.some(item=>item.id===initialOwnerId)?initialOwnerId:user.id);
  const [initialBefore] = useState(() => (task?.dependencies || []).map(item => item.id));
  const [initialAfter] = useState(() => task ? directLinks(task, allTasks).after.map(item => item.id) : []);
  const [dependencies, setDependencies] = useState(initialBefore);
  const [successors, setSuccessors] = useState(initialAfter);
  const [orderedBefore, setOrderedBefore] = useState(false);
  const [orderedAfter, setOrderedAfter] = useState(false);
  const dependencyChoices = [...new Map([...allTasks, ...(task?.dependencies || [])].map(item => [item.id, item])).values()].filter(item => item.id !== task?.id);
  const anchor = task?.id ?? 0;
  const dependencyGraph = [...allTasks, ...dependencyChoices.filter(item => !allTasks.some(t => t.id === item.id)), task || {id: anchor, dependencies: []}];
  const validDependencies = (before, after, strictBefore, strictAfter) => {
    try {
      const plan=planDependencyChanges(dependencyGraph,relativeEdges(anchor,before,after,strictBefore,strictAfter),relativeRemovals(anchor,initialBefore,initialAfter,before,after));
      return user.role==='ADMIN' || [...plan.additions,...plan.removals].every(edge=>edge.taskId===anchor || ['owner','editor'].includes(allTasks.find(item=>item.id===edge.taskId)?.currentUserRole));
    } catch { return false; }
  };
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
    const existing = tags.find(tag=>sameName(tag)&&canManageTag(tag,user)) || tags.find(tag=>sameName(tag)&&isSystemTag(tag)) || (task?.tags || []).find(sameName) || tags.find(sameName);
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
    const values = { name, description: form.get('description') };
    values.priority = Number(form.get('priority'));
    const day = form.get('deadlineDate'), time = form.get('deadlineTime');
    if (!day && time) { setError('Укажите дату срока или очистите время.'); return; }
    const deadline = day ? day + 'T' + (time || '23:59') : '';
    values.deadline = task && deadline === localDateTime(task.deadline) ? task.deadline : deadline ? new Date(deadline).toISOString() : null;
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
    try { await onSave(changes, { selectedTags, newTags, newMembers: newMembers.filter(member => task || member.userId !== ownerId || !adminCreate), dependencies, successors, initialBefore, initialAfter, orderedBefore, orderedAfter, ownerId, memberChanges }); } catch (err) { setError(err.message); } finally { saving.current = false; setBusy(false); }
  }
  return <dialog ref={dialog} className="panel task-form-dialog" aria-labelledby="task-form-title"
    onCancel={event => { event.preventDefault(); if (!busy) onCancel(); }}>
    <form className="stack" onSubmit={submit} aria-busy={busy}>
      <h2 id="task-form-title">{task ? 'Редактирование задачи' : 'Новая задача'}</h2>
      <fieldset className="task-form-body stack" disabled={busy}>
      {adminCreate && !task && <label>Владелец новой задачи<select required value={ownerId} onChange={event => {const id=Number(event.target.value);setOwnerId(id);setNewMembers(items=>items.filter(item=>item.userId!==id));}}>{(directory || [user]).map(item => <option value={item.id} key={item.id}>{item.username}</option>)}</select></label>}
      <label>Название<input name="name" defaultValue={task?.name} maxLength={255} required /></label>
      <label>Описание<textarea name="description" defaultValue={task?.description} maxLength={5000} rows={3} /></label>
      <div className="task-form-fields">
        <label>Приоритет<input name="priority" type="number" min="0" max="10" defaultValue={task?.priority ?? 5} required /></label>
        
        <label>Статус<select name="status" defaultValue={task?.status || 'planned'}>{Object.entries(statuses).map(([key,title]) => <option key={key} value={key}>{title}</option>)}</select></label>
      </div>
      <div className="deadline-fields"><span className="field-caption">Срок выполнения <HelpTip text="Можно оставить пустым. Если указана только дата, срок устанавливается на 23:59."/></span><div className="deadline-inputs"><label>Дата<input name="deadlineDate" type="date" onChange={e=>{if(!e.target.value)e.currentTarget.form.elements.deadlineTime.value='';}} defaultValue={localDateTime(task?.deadline).slice(0,10)} /></label><label>Время<input name="deadlineTime" type="time" step="60" defaultValue={localDateTime(task?.deadline).slice(11,16)} /></label><button type="button" className="secondary clear-deadline" onClick={e=>{const form=e.currentTarget.form;form.elements.deadlineDate.value='';form.elements.deadlineTime.value='';}}>Очистить</button></div></div>
      <div className="duration-field"><span className="duration-label">Длительность <HelpTip text="Оценка времени выполнения. При одинаковых приоритете и сроке сервер рекомендует сначала более короткую задачу."/></span><div className="duration-inputs"><label>Часы<input name="durationHours" type="number" min="0" max="35791394" step="1" placeholder="0" defaultValue={task?.estimatedDurationMinutes ? Math.floor(task.estimatedDurationMinutes / 60) : ''}/></label><label>Минуты<input name="durationMinutes" type="number" min="0" max="59" step="1" placeholder="0" defaultValue={task?.estimatedDurationMinutes ? task.estimatedDurationMinutes % 60 : ''}/></label></div></div>
      <FormSection title="Совместное выполнение" count={(task?.members || []).filter(member => member.role !== 'owner' && memberChanges[member.userId] !== null).length + newMembers.filter(member => task || !adminCreate || member.userId !== ownerId).length}>
        {!task && <div className="member-edit-row"><MemberAvatar username={adminCreate ? (directory || []).find(item=>item.id===ownerId)?.username || user.username : user.username}/><strong>{adminCreate ? (directory || []).find(item=>item.id===ownerId)?.username || user.username : user.username}</strong><span className="task-role">Владелец</span></div>}
        {canManageMembers ? <>
        <div className="member-form-list">{(task?.members || []).map(member => {
          const role = Object.prototype.hasOwnProperty.call(memberChanges, member.userId) ? memberChanges[member.userId] : member.role;
          return <div className="member-edit-row" key={member.userId}><MemberAvatar username={member.username}/><strong>{member.username}</strong>
            {member.role === 'owner' ? <span className="task-role">Владелец</span> : role === null ? <><small>Доступ будет удалён</small><button type="button" className="secondary" onClick={() => setMemberChanges(changes => {const next = {...changes}; delete next[member.userId]; return next;})}>Восстановить</button></> : <><select aria-label={'Роль ' + member.username} value={role} onChange={event => {const value=event.target.value;setMemberChanges(changes => {const next={...changes};if(value===member.role)delete next[member.userId];else next[member.userId]=value;return next;});}}><option value="editor">Редактор</option><option value="viewer">Читатель</option></select><button type="button" className="secondary icon-action" title="Убрать доступ" aria-label={'Убрать доступ у ' + member.username} onClick={() => setMemberChanges(changes => ({...changes,[member.userId]:null}))}>×</button></>}
          </div>;
        })}
        {newMembers.map(member => <div className="member-edit-row" key={member.userId}><MemberAvatar username={member.username}/><strong>{member.username}</strong><select aria-label={'Роль '+member.username} value={member.role} onChange={event=>setNewMembers(items=>items.map(item=>item.userId===member.userId?{...item,role:event.target.value}:item))}><option value="editor">Редактор</option><option value="viewer">Читатель</option></select><button type="button" className="secondary icon-action" aria-label={'Убрать '+member.username} onClick={() => setNewMembers(items => items.filter(item => item.userId !== member.userId))}>×</button></div>)}
        </div><MemberPicker selectedIds={[...(!task ? [adminCreate ? ownerId : user.id] : []), ...(task?.members || []).map(member => member.userId), ...newMembers.map(member => member.userId)]} busy={busy} onAdd={member => setNewMembers(items => [...items, member])} />
        </> : <><p>Управлять участниками может только владелец задачи (или администратор).</p>
          <div className="member-form-list">{(task?.members || []).map(member => <div className="member-view-row" key={member.userId}><MemberAvatar username={member.username}/><strong>{member.username}</strong><small>{roleLabels[member.role]}</small></div>)}</div></>}
      </FormSection>
      <FormSection title="Теги" count={selectedTags.length + newTags.length} sectionRef={tagsSection}>
        {tags.length > 0 && <div className="stack" role="group" aria-label="Доступные для назначения теги">
          {attachedOnlyTags.length > 0 && <strong>Доступные для назначения</strong>}
          <div className="choice-list tag-choice-list" tabIndex={0} role="group" aria-label="Список доступных тегов">{tags.map(tag => <label className="check-option" key={tag.id}><input type="checkbox" checked={selectedTags.includes(tag.id)} onChange={event => toggleTag(tag.id, event.target.checked)} /><span className="tag-choice-name">{tag.name}{adminCreate&&tag.ownerUsername&&<small className="tag-owner-name"> · {tag.ownerUsername}</small>}</span></label>)}</div>
        </div>}
        {attachedOnlyTags.length > 0 && <div className="stack" role="group" aria-label="Уже назначенные теги вне доступного списка">
          <strong>Уже назначенные теги</strong>
          <small>Эти теги отсутствуют в списке доступных для назначения. Их можно оставить или убрать из задачи. После сохранения повторное назначение может быть недоступно.</small>
          <div className="choice-list tag-choice-list" tabIndex={0} role="group" aria-label="Список уже назначенных тегов">{attachedOnlyTags.map(tag => <label className="check-option" key={tag.id}><input type="checkbox" checked={selectedTags.includes(tag.id)} onChange={event => toggleTag(tag.id, event.target.checked)} /><span className="tag-choice-name">{tag.name}{adminCreate&&tag.ownerUsername&&<small className="tag-owner-name"> · {tag.ownerUsername}</small>}</span></label>)}</div>
        </div>}
        <div className="row">{newTags.map(name => <span className="tag" key={name}>{name}<button type="button" className="secondary" aria-label={'Убрать новый тег ' + name} onClick={() => setNewTags(items => items.filter(item => item !== name))}>×</button></span>)}</div>
        <label>Свой тег<input value={tagName} maxLength={50} onChange={event => setTagName(event.target.value)} onKeyDown={event => { if (event.key === 'Enter') { event.preventDefault(); queueTag(); } }} /></label><button type="button" className="secondary" disabled={!tagName.trim() || busy} onClick={queueTag}>Добавить тег в задачу</button>
      </FormSection>
      <FormSection title="Связи с другими задачами" count={dependencies.length + successors.length} sectionRef={dependenciesSection}>
        <div className="dependency-grid">
        <DependencyGroup title="До задачи" help="Все выбранные задачи должны завершиться раньше текущей." choices={dependencyChoices} selected={dependencies} otherSelected={successors} onChange={ids => {setDependencies(ids); setError('');}} ordered={orderedBefore} onOrdered={setOrderedBefore} canChoose={(ids,strict) => validDependencies(ids, successors, strict, orderedAfter)}/>
        <DependencyGroup title="После задачи" help="Выбранные задачи будут зависеть от текущей." choices={dependencyChoices} selected={successors} otherSelected={dependencies} onChange={ids => {setSuccessors(ids); setError('');}} ordered={orderedAfter} onOrdered={setOrderedAfter} canChoose={(ids,strict) => validDependencies(dependencies, ids, orderedBefore, strict)}/>
        </div>{!dependenciesValid && <p role="alert">Измените конфликтующие связи.</p>}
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

function MemberAvatar({username}) { return <span className="member-avatar" aria-hidden="true">{(username||'?').slice(0,1).toUpperCase()}</span>; }
function MembersDisclosure({task,revision}) {
  const [open,setOpen]=useState(false),[members,setMembers]=useState(null),[error,setError]=useState(''),[retry,setRetry]=useState(0);
  const [position,setPosition]=useState(null);
  const root=useRef(null), trigger=useRef(null), popup=useRef(null);
  function place(){
    const rect=trigger.current.getBoundingClientRect();
    const width=Math.min(300,window.innerWidth-24);
    const below=window.innerHeight-rect.bottom-20, above=rect.top-20;
    const upward=below<270&&above>below;
    setPosition({left:Math.max(12,Math.min(rect.right-width,window.innerWidth-width-12)),width,
      ...(upward?{bottom:window.innerHeight-rect.top+9}:{top:rect.bottom+9}),
      maxHeight:Math.max(70,(upward?above:below)-54)});
  }
  useEffect(()=>{
    if(!open)return;
    const controller=new AbortController();setMembers(null);setError('');
    api('/tasks/'+task.id+'/members','GET',undefined,controller.signal).then(result=>{if(!controller.signal.aborted)setMembers(result);}).catch(err=>{if(!controller.signal.aborted)setError(err.message);});return()=>controller.abort();
  },[open,task.id,revision,retry]);
  useEffect(()=>{
    if(!open)return;
    const outside=e=>{if(!root.current?.contains(e.target))setOpen(false);};
    const key=e=>{if(e.key==='Escape'){setOpen(false);trigger.current?.focus();}};
    const scroll=e=>{if(!popup.current?.contains(e.target))setOpen(false);};
    const resize=()=>setOpen(false);
    document.addEventListener('pointerdown',outside);document.addEventListener('keydown',key);
    window.addEventListener('scroll',scroll,true);window.addEventListener('resize',resize);
    return()=>{document.removeEventListener('pointerdown',outside);document.removeEventListener('keydown',key);window.removeEventListener('scroll',scroll,true);window.removeEventListener('resize',resize);};
  },[open]);
  if(task.memberCount<=1)return null;
  return <div className="members-disclosure" ref={root}><button ref={trigger} type="button" className="secondary member-count" aria-expanded={open} aria-controls={open?'task-members-'+task.id:undefined} aria-label={'Участники задачи: '+task.memberCount} title="Показать участников" onClick={()=>{if(!open)place();setOpen(!open);}}><svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round"><circle cx="9" cy="8" r="3"/><path d="M3 19v-2a6 6 0 0 1 12 0v2M16 5a3 3 0 0 1 0 6m5 8v-2a6 6 0 0 0-3-5"/></svg>{task.memberCount}<span>уч.</span><span aria-hidden="true">{open?'▴':'▾'}</span></button>
    {open&&position&&<div ref={popup} id={'task-members-'+task.id} className="members-popover" style={{left:position.left,width:position.width,top:position.top,bottom:position.bottom}} role="region" aria-label="Участники задачи">
      <div className="members-popover-heading"><strong>Участники</strong><small>{task.memberCount}</small></div>
      <div className="members-popover-list" style={{maxHeight:Math.min(5*42,position.maxHeight)}} tabIndex={0} aria-label="Список участников">
        {error?<div className="stack"><small role="alert">{error}</small><button type="button" className="secondary" onClick={()=>setRetry(n=>n+1)}>Повторить</button></div>:members===null?<small role="status">Загрузка…</small>:members.length===0?<small>Нет участников</small>:members.map(member=><div className="member-view-row" key={member.userId}><MemberAvatar username={member.username}/><strong title={member.username}>{member.username}</strong><small>{roleLabels[member.role]}</small></div>)}
      </div>
    </div>}</div>;
}

function MemberPicker({ selectedIds = [], onAdd, busy }) {
  const [search, setSearch] = useState('');
  const [results, setResults] = useState([]);
  const [selected, setSelected] = useState(null);
  const [role, setRole] = useState('editor');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [retry, setRetry] = useState(0);
  const query = search.trim();
  useEffect(() => {
    const controller = new AbortController();
    setResults([]); setError(''); setLoading(Boolean(query));
    if (!query) return () => controller.abort();
    const timer = setTimeout(async () => {
      try { const list = await api('/users/search?' + new URLSearchParams({query}), 'GET', undefined, controller.signal); if (!controller.signal.aborted) setResults(list); }
      catch (err) { if (!controller.signal.aborted) setError(err.message); }
      finally { if (!controller.signal.aborted) setLoading(false); }
    }, 250);
    return () => {clearTimeout(timer);controller.abort();};
  }, [query,retry]);
  const choices = results.filter(item => !selectedIds.includes(item.id));
  const valid = selected && !selectedIds.includes(selected.id);
  return <div className="member-picker stack">
    <label className="member-search-label">Найти участника<input type="search" maxLength={50} autoComplete="off" value={search} onKeyDown={event=>{if(event.key==='Enter')event.preventDefault();}} onChange={event => {const value=event.target.value;setSelected(null);if(value.trim()!==query){setResults([]);setError('');setLoading(Boolean(value.trim()));}setSearch(value);}} placeholder="Логин пользователя" aria-label="Поиск пользователя по логину"/></label>
    {!selected && query && <div className="member-search-results" aria-live="polite">
      {loading ? <small>Поиск…</small> : error ? <div className="stack"><small role="alert">{error}</small><button type="button" className="secondary" onClick={() => setRetry(n=>n+1)}>Повторить</button></div> : choices.length ? choices.map(item => <button key={item.id} type="button" className="secondary member-result" onClick={() => setSelected(item)}><span className="member-avatar" aria-hidden="true">{item.username.slice(0,1).toUpperCase()}</span><strong>{item.username}</strong><span aria-hidden="true">＋</span></button>) : <small>Нет доступных совпадений. Уточните логин.</small>}
    </div>}
    {valid && <div className="member-selection"><div className="row"><span className="member-avatar" aria-hidden="true">{selected.username.slice(0,1).toUpperCase()}</span><strong className="record-name">{selected.username}</strong><button type="button" className="secondary icon-action" aria-label="Отменить выбор" onClick={() => setSelected(null)}>×</button></div><div className="member-add-controls"><label>Роль<select value={role} onChange={event => setRole(event.target.value)}><option value="editor">Редактор</option><option value="viewer">Читатель</option></select></label><button type="button" disabled={busy} onClick={() => {onAdd({userId:selected.id,username:selected.username,role});setSelected(null);setSearch('');}}>Добавить</button></div><small>{role === 'editor' ? 'Может редактировать задачу.' : 'Может только просматривать задачу.'}</small></div>}
  </div>;
}

function TaskDetails({ task, onClose, onStatusChange, statusBusy, readOnly }) {
  return <section className="panel stack task-detail-page" aria-labelledby="task-details-title">
    <header className="row heading"><h1 id="task-details-title">{task.name}</h1><button type="button" className="secondary" onClick={onClose}>К списку задач</button></header>
    <div className="row"><TaskStatusPicker task={task} onChange={onStatusChange} disabled={statusBusy} readOnly={readOnly}/><span className="task-role">Приоритет {task.priority}</span><DurationLabel task={task}/></div>
    <dl className="detail-meta"><div><dt>Срок выполнения</dt><dd>{task.deadline ? new Date(task.deadline).toLocaleString('ru-RU', {year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit'}) : 'Не указан'}</dd></div><div><dt>Дата создания</dt><dd>{task.createdAt ? new Date(task.createdAt).toLocaleString('ru-RU') : 'Не указана'}</dd></div></dl>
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
<<<<<<< Updated upstream
  return <div className="task-reading stack">
    <div className="row task-actions">
      <button type="button" className="secondary read-action" aria-expanded={open} onClick={toggle}>{open ? 'Свернуть описание' : 'Читать описание'}</button>
=======
  return <div className={renderHeader ? "ranking-reading" : "task-reading stack"}>
    {renderHeader ? renderHeader(<button type="button" className="secondary ranking-description-toggle" aria-expanded={open} aria-label={open ? 'Свернуть описание' : 'Читать описание'} title={open ? 'Свернуть описание' : 'Читать описание'} onClick={toggle}><svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><path d={open ? 'M6 15l6-6 6 6' : 'M6 9l6 6 6-6'}/></svg></button>) : <div className="row task-actions">
      <button type="button" className="secondary read-action text-action" aria-expanded={open} onClick={toggle}>{open ? 'Свернуть описание' : 'Читать описание'} <span aria-hidden="true">{open?'▴':'▾'}</span></button>
>>>>>>> Stashed changes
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

<<<<<<< Updated upstream
=======
function RankingTaskHeading({ task, toggle }) {
  return <div className="task-title-deadline ranking-title-deadline"><div className="ranking-name-toggle"><h2 className="task-name">{task.name}</h2>{toggle}</div><small className="task-deadline">{task.deadline ? 'Срок: ' + new Date(task.deadline).toLocaleString('ru-RU', {year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit'}) : 'Без срока'}</small></div>;
}

>>>>>>> Stashed changes
function TaskRanking({ tasks, allTasks, showLinks = true, showOwner=false, dataRevision }) {
  if (!tasks.length) return <p className="insight-empty">Задач пока нет.</p>;
  return <ol className="ranking-list" role="list">
    {tasks.map((task, index) => <li key={task.id}>
      <span className="ranking-position" aria-hidden="true">{index + 1}</span>
      <div className="ranking-task">
<<<<<<< Updated upstream
        {showLinks ? <TaskLinkDisclosure task={task} allTasks={allTasks}><h2 className="task-name">{task.name}</h2></TaskLinkDisclosure> : <h2 className="task-name">{task.name}</h2>}
        <div className="row"><span className="task-role">Приоритет {task.priority}</span><DurationLabel task={task}/>{showOwner&&<small>Владелец: {task.owner?.username||'—'}</small>}</div>
        <TaskDescription taskId={task.id} revision={dataRevision}/>
=======
        <TaskDescription taskId={task.id} revision={dataRevision} renderHeader={toggle => {
          const heading = <RankingTaskHeading task={task} toggle={toggle}/>;
          return <>{showLinks ? <TaskLinkDisclosure task={task} allTasks={allTasks}>{heading}</TaskLinkDisclosure> : heading}
            <div className="row"><span className="task-role">Приоритет {task.priority}</span><DurationLabel task={task}/>{showOwner&&<small>Владелец: {task.owner?.username||'—'}</small>}</div></>;
        }}/>
>>>>>>> Stashed changes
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
      })}</div><div className="priority-legend">{distribution.map(({priority,count}) => <div className="priority-legend-item" key={priority} title={count+' задач'}><span className="priority-swatch" style={{background:priorityColors[priority] || '#475569'}}/><span>Приоритет {priority}</span><small>{(count/total*100).toLocaleString('ru-RU',{maximumFractionDigits:1})}%</small></div>)}</div></> : <p>Пока нет задач для статистики.</p>}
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
  const taskMap = new Map(allTasks.map(task=>[task.id,task]));
  const requestedIds = new Set(requested.map(task=>task.id));
  function missingPredecessors(task, included){
    const missing=new Map(),seen=new Set([task.id]);
    function visit(item){for(const dep of item.dependencies||[]){
      if(seen.has(dep.id))continue;seen.add(dep.id);
      const full=taskMap.get(dep.id)||dep;if(full.status==='completed')continue;
      if(!included.has(dep.id))missing.set(dep.id,full);
      if(taskMap.has(dep.id))visit(full);
    }} visit(task);return [...missing.values()];
  }
  const draftIds=new Set(draft);
  const draftMissing=new Map(activeTasks.filter(task=>draftIds.has(task.id)).map(task=>[task.id,missingPredecessors(task,draftIds)]));
  const excludedDetails=excluded.map(task=>({task,missing:missingPredecessors(task,requestedIds)}));
  const addableMissing=[...new Set(excludedDetails.flatMap(item=>item.missing.filter(dep=>activeIds.has(dep.id)).map(dep=>dep.id)))];
  function includeMissing(){const ids=[...new Set([...requestedIds,...addableMissing])];setSelected(ids);setSelection(ids);setMode('selected');setRevision(n=>n+1);}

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
    {tab === 'plan' && <section className="recommendation-controls stack" aria-label="Режим рекомендаций">
      <div className="row plan-modes" role="group" aria-label="Режим рекомендаций">
        <button type="button" aria-pressed={mode === 'all'} className={mode === 'all' ? '' : 'secondary'} onClick={() => {setMode('all');setSelection(null);setRevision(n => n+1);}}>Все задачи</button>
        <button type="button" aria-pressed={mode === 'selected'} className={mode === 'selected' ? '' : 'secondary'} onClick={() => setMode('selected')}>Выбрать задачи</button>
      </div>
      {mode === 'selected' && <div className="box stack plan-selection">
        <label>Найти в списке<input type="search" value={search} onChange={event => setSearch(event.target.value)} placeholder="Название задачи" /></label>
        <div className="row heading"><strong>Выбрано: {draft.length} из {activeTasks.length}</strong><div className="row"><button type="button" className="secondary" disabled={!listReady || !matching.length} onClick={() => setSelected(ids => [...new Set([...ids, ...matching.map(task => task.id)])])}>{search.trim() ? 'Выбрать найденные' : 'Выбрать все'}</button><button type="button" className="secondary" disabled={!draft.length} onClick={() => setSelected([])}>Очистить</button></div></div>
        {listError && <div className="row"><p role="alert">Не удалось загрузить список: {listError}</p><button type="button" className="secondary" onClick={onReloadList}>Повторить загрузку</button></div>}
        {!listReady ? (listError ? null : <p role="status">Загрузка списка задач…</p>) : !matching.length ? <p>{activeTasks.length ? 'По этому названию ничего не найдено.' : 'Нет незавершённых задач.'}</p> : <div className="choice-list recommendation-choices" tabIndex={0} role="group" aria-label="Выбор задач для рекомендуемого порядка">{matching.map(item => <label className="check-option" key={item.id}><input type="checkbox" checked={draft.includes(item.id)} onChange={event => setSelected(ids => event.target.checked ? [...new Set([...ids,item.id])] : ids.filter(id => id !== item.id))}/><span className="record-name" title={item.name}>{item.name}</span>{draftMissing.get(item.id)?.length>0&&<span className="missing-mark" title={'Не выбраны предшественники: '+draftMissing.get(item.id).map(dep=>dep.name).join(', ')} aria-label="Не выбраны предшественники">!</span>}<TaskStatus status={item.status}/></label>)}</div>}
        <button type="button" disabled={!listReady || !draft.length} onClick={() => {setSelection([...draft]);setRevision(n => n+1);}}>Рассчитать для выбранных ({draft.length})</button>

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
<<<<<<< Updated upstream
        {tab === 'plan' && listReady && excluded.length > 0 && <section className="box stack excluded-tasks"><div className="row heading"><h3>Не вошли в порядок ({excluded.length})</h3><HelpTip text="Сервер не включил эти задачи. Незавершённые предшественники должны быть доступны и включены в расчёт."/></div>{selection!==null&&addableMissing.length>0&&<button type="button" className="secondary" onClick={includeMissing}>Добавить предшествующие ({addableMissing.length}) и пересчитать</button>}<ul className="record-list">{excludedDetails.map(({task,missing})=><li key={task.id} className="stack"><div className="row"><span className="missing-mark" aria-hidden="true">!</span><strong className="record-name">{task.name}</strong></div>{missing.length?<div className="row missing-dependencies"><small>Не выбраны:</small>{missing.map(dep=><span className="tag" key={dep.id} title={activeIds.has(dep.id)?'Можно добавить в выбор':'Недоступна для выбора'}>{dep.name}{!activeIds.has(dep.id)&&' · недоступна'}</span>)}</div>:<small>Причина не определена по доступным данным.</small>}<TaskDescription taskId={task.id} revision={dataRevision}/></li>)}</ul></section>}
=======
        {tab === 'plan' && listReady && excluded.length > 0 && <section className="box stack excluded-tasks"><div className="row heading"><h3>Исключённые задачи ({excluded.length}) <HelpTip text="Незавершённые предшественники должны быть доступны и включены в расчёт."/></h3></div>{selection!==null&&addableMissing.length>0&&<button type="button" className="secondary" onClick={includeMissing}>Добавить предшествующие ({addableMissing.length}) и пересчитать</button>}<ul className="record-list">{excludedDetails.map(({task,missing})=><li key={task.id} className="stack"><TaskDescription taskId={task.id} revision={dataRevision} renderHeader={toggle => <div className="row ranking-excluded-heading"><span className="missing-mark" aria-hidden="true">!</span><RankingTaskHeading task={task} toggle={toggle}/></div>}/>{missing.length?<div className="row missing-dependencies"><small>Не выбраны:</small>{missing.map(dep=><span className="tag" key={dep.id} title={activeIds.has(dep.id)?'Можно добавить в выбор':'Недоступна для выбора'}>{dep.name}{!activeIds.has(dep.id)&&' · недоступна'}</span>)}</div>:null}</li>)}</ul></section>}
>>>>>>> Stashed changes

      </>}
  </section>;
}

function LinkDialog({ task, allTasks, onClose, onLinked, user, adminArea=false }) {
  const listPath=adminArea?'/admin/tasks':'/tasks';
  const dialog=useRef(null), saving=useRef(false);
  const [snapshot,setSnapshot]=useState(null), [error,setError]=useState(''), [busy,setBusy]=useState(false), [loading,setLoading]=useState(true), [reload,setReload]=useState(0);
  const [before,setBefore]=useState([]),[after,setAfter]=useState([]),[orderedBefore,setOrderedBefore]=useState(false),[orderedAfter,setOrderedAfter]=useState(false);
  const current=snapshot?.task||task;
  const tasks=snapshot?.tasks||allTasks;
  const original=directLinks(current,tasks);
  const initialBefore=original.before.map(item=>item.id),initialAfter=original.after.map(item=>item.id);
  const choices=[...new Map([...original.before,...tasks].map(item=>[item.id,item])).values()].filter(item=>item.id!==task.id);
  const graph=[...tasks,current];
  function plan(b,a,ob,oa,g=graph,ib=initialBefore,ia=initialAfter){
    return planDependencyChanges(g,relativeEdges(task.id,b,a,ob,oa),relativeRemovals(task.id,ib,ia,b,a));
  }
  function valid(b,a,ob,oa){
    try {const changes=plan(b,a,ob,oa);return user.role==='ADMIN'||[...changes.additions,...changes.removals].every(edge=>edge.taskId===task.id||['owner','editor'].includes(tasks.find(item=>item.id===edge.taskId)?.currentUserRole));} catch{return false;}
  }
  const validDraft=valid(before,after,orderedBefore,orderedAfter);
  let changed=false;
  if(snapshot&&validDraft){const p=plan(before,after,orderedBefore,orderedAfter);changed=Boolean(p.additions.length||p.removals.length);}
  useEffect(()=>{const el=dialog.current;el.showModal();return()=>el.close();},[]);
  useEffect(()=>{
    const controller=new AbortController();setLoading(true);setError('');
    Promise.all([api('/tasks/'+task.id,'GET',undefined,controller.signal),fetchTaskList(listPath,controller.signal)]).then(([full,list])=>{
      if(controller.signal.aborted)return;
      const links=directLinks(full,list.tasks);setSnapshot({task:full,tasks:list.tasks});setBefore(links.before.map(x=>x.id));setAfter(links.after.map(x=>x.id));setOrderedBefore(false);setOrderedAfter(false);setLoading(false);
    }).catch(err=>{if(!controller.signal.aborted){setSnapshot(null);setLoading(false);setError(err.message);}});
    return()=>controller.abort();
  },[task.id,listPath,reload]);
  async function submit(event){
    event.preventDefault();if(saving.current||loading||!snapshot||!validDraft||!changed)return;
    saving.current=true;setBusy(true);setError('');
    try{
      const [full,list]=await Promise.all([api('/tasks/'+task.id),fetchTaskList(listPath)]);
      const fresh=directLinks(full,list.tasks);
      const same=(a,b)=>a.length===b.length&&a.every(id=>b.includes(id));
      if(!same(initialBefore,fresh.before.map(x=>x.id))||!same(initialAfter,fresh.after.map(x=>x.id)))throw new Error('Связи изменились на сервере. Обновите список и повторите выбор.');
      const changes=plan(before,after,orderedBefore,orderedAfter,[...list.tasks,full]);
      await checkDependencyPermissions(changes,user);
      await writeDependencyChanges(changes,task.id,task.id);
      await onLinked(task.id);
    }catch(err){
      setError(err.message+' Обновите список перед повторным сохранением.');setSnapshot(null);
    }finally{saving.current=false;setBusy(false);}
  }
  return <dialog ref={dialog} className="panel link-dialog chain-dialog" aria-labelledby="link-title" onCancel={e=>{e.preventDefault();if(!busy)onClose();}}>
    <form className="stack" onSubmit={submit}>
      <div className="dependency-heading"><h2 id="link-title">Связи задачи <HelpTip text="Отмечайте и снимайте галочки, чтобы добавлять и удалять связи. Для перемены направления сначала снимите галочку. Строгий порядок создаёт дополнительные зависимости внутри группы; существующие связи между другими задачами сохраняются."/></h2></div>
      <p className="chain-current"><strong>{current.name}</strong></p>
      {loading?<p role="status">Загрузка…</p>:!snapshot?<button type="button" className="secondary" onClick={()=>setReload(n=>n+1)}>Обновить связи</button>:<fieldset disabled={busy} className="link-editor-fields"><legend className="sr-only">Редактирование зависимостей</legend><div className="dependency-grid">
        <DependencyGroup title="До задачи" help="Выбранные задачи выполняются до текущей. Снимите галочку, чтобы удалить связь." choices={choices} selected={before} otherSelected={after} onChange={ids=>{setBefore(ids);setError('');}} ordered={orderedBefore} onOrdered={setOrderedBefore} canChoose={(ids,strict)=>valid(ids,after,strict,orderedAfter)}/>
        <DependencyGroup title="После задачи" help="Выбранные задачи выполняются после текущей. Снимите галочку, чтобы удалить связь." choices={choices} selected={after} otherSelected={before} onChange={ids=>{setAfter(ids);setError('');}} ordered={orderedAfter} onOrdered={setOrderedAfter} canChoose={(ids,strict)=>valid(before,ids,orderedBefore,strict)}/>
      </div></fieldset>}
      {error&&<p role="alert">{error}</p>}
      <div className="row link-editor-actions"><button disabled={busy||loading||!snapshot||!validDraft||!changed}>{busy?'Сохраняю…':'Сохранить связи'}</button><button type="button" className="secondary" autoFocus disabled={busy} onClick={onClose}>Закрыть</button></div>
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
  const [tagOpen, setTagOpen] = useState(false);
  const tagDialog=useRef(null);
  useEffect(()=>{if(!tagOpen)return;const el=tagDialog.current;el.showModal();return()=>el.close();},[tagOpen]);
  const [remove, setRemove] = useState(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const reload = useCallback(async () => setItems(await api('/tags?scope=VISIBLE')), []);
  useEffect(() => { reload().catch(err => setError(err.message)); }, [reload]);
  async function refreshAfterTagChange(message) {
    const results = await Promise.allSettled([reload(), onChanged()]);
    const failed = results.filter(result => result.status === 'rejected');
    if (failed.length) setError(message + ' Не удалось обновить данные: ' + failed.map(result => result.reason.message).join('; '));
  }
  async function submit(event) {
    event.preventDefault(); if (!name.trim() || busy) return;
    setBusy(true); setError('');
    try { await api(editing ? '/tags/' + editing.id : '/tags', editing ? 'PATCH' : 'POST', { name: name.trim() }); setEditing(null); setName(''); setTagOpen(false); await refreshAfterTagChange('Тег сохранён.'); }
    catch (err) { setError(err.message); } finally { setBusy(false); }
  }
  return <section className="panel stack"><div className="row heading"><h1>Теги</h1><button type="button" disabled={busy} onClick={()=>{setEditing(null);setName('');setError('');setTagOpen(true);}}>+ Создать тег</button></div>
    {tagOpen&&<dialog ref={tagDialog} className="panel link-dialog" aria-labelledby="tag-dialog-title" onCancel={e=>{e.preventDefault();if(!busy)setTagOpen(false);}}><form className="stack" onSubmit={submit}><h2 id="tag-dialog-title">{editing?'Изменить тег':'Новый тег'}</h2><label>Название тега<input autoFocus value={name} onChange={e=>setName(e.target.value)} maxLength={50} required disabled={busy}/></label>{error&&<p role="alert">{error}</p>}<div className="row"><button disabled={busy||!name.trim()}>{busy?'Сохраняю…':'Сохранить'}</button><button type="button" className="secondary" disabled={busy} onClick={()=>{setTagOpen(false);setError('');}}>Отмена</button></div></form></dialog>}
    {!tagOpen && error && <div className="row"><p role="alert">{error}</p><button type="button" className="secondary" disabled={busy} onClick={() => {setError(''); refreshAfterTagChange('Повторная загрузка.');}}>Обновить данные</button></div>}{items === null ? (error ? null : <p role="status">Загрузка…</p>) : items.length ? <ul className="record-list">{items.map(item => <li className="row" key={item.id}><span className="tag-list-name"><span className="tag">{item.name}</span></span>{isSystemTag(item) ? <SystemTagLabel tag={item}/> : !canManageTag(item,user) ? <small title="Этот тег принадлежит другому пользователю">Чужой · только просмотр</small> : <><button className="secondary" disabled={busy} onClick={() => {setEditing(item);setName(item.name);setError('');setTagOpen(true);}}>Изменить</button><button className="danger-action" disabled={busy} onClick={() => setRemove(item)}>Удалить</button></>}</li>)}</ul> : <p>Тегов пока нет.</p>}
    {remove && <ConfirmDialog title="Удаление тега" message={'Удалить тег «' + remove.name + '» из справочника?'} onClose={() => setRemove(null)} onConfirm={async () => { await api('/tags/' + remove.id, 'DELETE'); setError(''); await refreshAfterTagChange('Тег удалён.'); }} />}
  </section>;
}

function importExample(format, admin, ownerId, withLinks) {
  const common = admin ? {ownerUserId:ownerId || 1} : {};
  const items = [{...common,name:'Подготовить отчёт',description:'Собрать результаты',priority:5,deadline:'2026-12-20T18:00:00+03:00',estimatedDurationMinutes:90}, {...common,name:'Проверить отчёт',description:null,priority:7,deadline:null,estimatedDurationMinutes:null}];
  if (withLinks) {items[0].taskKey='report';items[0].dependencyKeys=[];items[1].taskKey='review';items[1].dependencyKeys=['report'];}
  if (format==='json') return JSON.stringify(items,null,2);
  return Object.keys(items[0]).join(',')+'\n'+items.map(item=>Object.values(item).map(value=>value==null?'':Array.isArray(value)?value.join(';'):typeof value==='number'?String(value):'"'+String(value).replaceAll('"','""')+'"').join(',')).join('\n');
}
function ImportTasks({onImported,compact=false,admin=false,directory=[]}) {
  const [open,setOpen]=useState(false),[file,setFile]=useState(null),[busy,setBusy]=useState(false),[error,setError]=useState('');
  const [ownerId,setOwnerId]=useState(''),[withLinks,setWithLinks]=useState(false),[exampleFormat,setExampleFormat]=useState('');const exampleOwnerId=Number(ownerId)||directory?.[0]?.id||1;const inputRef=useRef(null),dialogRef=useRef(null);
  useEffect(()=>{if(!open)return;const dialog=dialogRef.current;dialog.showModal();return()=>dialog.close();},[open]);
  function close(){if(busy)return;setOpen(false);setFile(null);setError('');}
  function select(e){const chosen=e.target.files?.[0];e.target.value='';if(!chosen)return;setError('');setFile(null);if(!/\.(csv|json)$/i.test(chosen.name)){setError('Поддерживаются только файлы CSV и JSON.');return;}if(!chosen.size){setError('Файл не должен быть пустым.');return;}setFile(chosen);}
  async function submit(){if(!file||busy)return;setBusy(true);setError('');try{const data=new FormData();data.append('file',file);await api(admin?'/admin/tasks/import':'/tasks/import','POST',data);setFile(null);setOpen(false);try{await onImported();}catch(err){setError('Импорт выполнен, но обновить список не удалось: '+err.message);}}catch(err){setError(err.message.replace(/ISO 8601 с часовым поясом/g,'вида 2026-12-20T18:00:00+03:00'));}finally{setBusy(false);}}
  return <div className={'import-control'+(compact?' compact':'')}><button type="button" className="secondary" disabled={busy} onClick={()=>{setOpen(true);setError('');}}>Загрузить CSV / JSON</button>{!open&&error&&<p role="alert">{error}</p>}{open&&<dialog ref={dialogRef} className="panel link-dialog" aria-labelledby="import-title" onCancel={e=>{e.preventDefault();close();}}><div className="stack"><h2 id="import-title">Импорт задач</h2><input ref={inputRef} type="file" accept=".csv,.json" onChange={select} hidden/><div className="import-file-row"><button type="button" className="secondary" disabled={busy} onClick={()=>inputRef.current?.click()}>{file?'Заменить файл':'Выбрать файл'}</button><small>{file?.name||'Файл не выбран'}</small></div><details className="import-format"><summary>Формат и примеры</summary><p>Все основные столбцы CSV и поля JSON из примера должны присутствовать. Название и приоритет обязательны; описание, срок и длительность можно не заполнять. В JSON укажите null без кавычек, в CSV оставьте соответствующую ячейку пустой, сохранив запятые. {admin?'ID владельца обязателен.':''}</p><p>Срок указывайте как в примере: год-месяц-день, затем T, часы и минуты, секунды и часовой пояс (например, +03:00). Длительность — целое число минут.</p>{admin&&<label>Владелец в примере<select value={ownerId} onChange={e=>setOwnerId(e.target.value)}><option value="">{directory?.[0]?.username ? directory[0].username+' · ID '+exampleOwnerId : 'Пример ID: '+exampleOwnerId}</option>{(directory||[]).map(item=><option value={item.id} key={item.id}>{item.username} · ID {item.id}</option>)}</select></label>}<label className="check-option"><input type="checkbox" checked={withLinks} onChange={e=>setWithLinks(e.target.checked)}/>Пример со связями задач</label>{withLinks&&<small>taskKey — уникальный ключ задачи внутри файла, dependencyKeys — ключи её предшественников. В CSV разделяйте ключи точкой с запятой, в JSON используйте массив строк.</small>}<div className="row import-example-tabs">{['csv','json'].map(format=><button key={format} type="button" className="secondary" aria-expanded={exampleFormat===format} onClick={()=>setExampleFormat(old=>old===format?'':format)}>Пример {format.toUpperCase()} {exampleFormat===format?'▴':'▾'}</button>)}</div>{exampleFormat&&<pre className="import-example"><code>{importExample(exampleFormat,admin,exampleOwnerId,withLinks)}</code></pre>}</details>{error&&<p role="alert" className="import-error">{error}</p>}<div className="row"><button disabled={busy||!file} onClick={submit}>{busy?'Загружаю…':'Импортировать'}</button><button className="secondary" disabled={busy} onClick={close}>Отмена</button></div></div></dialog>}</div>;
}

function Workspace({ user, onLogout, tab, onTabChange, routeTaskId, onTaskRoute, adminArea=false, initialAdminUserId='' }) {
  const [adminFilter,setAdminFilter]=useState(()=>initialAdminUserId?[initialAdminUserId]:[]);
  const [adminFilterQuery,setAdminFilterQuery]=useState('');
  const tasksBase=adminArea?'/admin/tasks':'/tasks';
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
  const [directoryError,setDirectoryError]=useState('');
  const [directoryRevision,setDirectoryRevision]=useState(0);
  useEffect(() => { if (user.role !== 'ADMIN') return; const controller=new AbortController();setDirectoryError('');api('/admin/users','GET',undefined,controller.signal).then(items=>{if(!controller.signal.aborted)setDirectory(items);}).catch(err=>{if(!controller.signal.aborted)setDirectoryError(err.message);});return()=>controller.abort(); }, [user.role,directoryRevision]);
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
  useEffect(() => { if (!importNotice) return; const timer = setTimeout(() => setImportNotice(''), 3500); return () => clearTimeout(timer); }, [importNotice]);
  const [taskRoles, setTaskRoles] = useState({});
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
<<<<<<< Updated upstream
      listLabel = 'Сортировка: ' + algorithms[sortAlgorithm];
=======
      listLabel = 'Сортировка: ' + algorithms[effectiveSortAlgorithm];
>>>>>>> Stashed changes
    }
    const name = query.trim() ? query : '';
    if (!adminArea && adminUserId != null && serverSortFields.has(sort) && name) params.set('query',name);
    if(adminArea){
      adminFilter.forEach(id=>params.append('userIds',id));
      if(name)params.set('query',name);
<<<<<<< Updated upstream
      if(serverSortFields.has(sort))params.set('algorithm',sortAlgorithm);
    }
    const requests = [
      fetchTaskList(tasksBase, controller.signal),
      params.size ? fetchTaskList(adminArea?tasksBase+'?'+params:taskListPath(params, adminUserId, serverSortFields.has(sort) ? sortAlgorithm : null), controller.signal) : null,
      !adminArea&&name ? fetchTaskList('/tasks/search?' + new URLSearchParams({ name }), controller.signal) : null,
=======
      if(serverSortFields.has(sort))params.set('algorithm',effectiveSortAlgorithm);
    }
    const requests = [
      fetchTaskList(tasksBase, controller.signal),
      params.size ? fetchTaskList(adminArea?tasksBase+'?'+params:taskListPath(params, adminUserId, serverSortFields.has(sort) ? effectiveSortAlgorithm : null), controller.signal) : null,
      !adminArea&&name ? fetchTaskList('/tasks/search?' + new URLSearchParams({ name }), controller.signal) : null,
      adminArea&&name ? fetchTaskList('/admin/tasks?' + new URLSearchParams([['query',name],...adminFilter.map(id=>['userIds',id])]), controller.signal) : null,
>>>>>>> Stashed changes
    ];
    try {
      const [all, filtered, matches] = await Promise.all(requests);
      // При быстром вводе ответ на предыдущий запрос может прийти последним.
      if (request !== requestNumber.current) return;
      const list = filtered || all;
      const matchedIds = matches && new Set(matches.tasks.map(task => task.id));
      setAllTasks(all.tasks);
      setTaskRoles(Object.fromEntries(all.tasks.map(task => [task.id,task.currentUserRole])));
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
  }, [status, tagFilter, priority, deadlineFrom, deadlineTo, invalidDateRange, sort, direction, sortAlgorithm, query, adminUserId, adminArea, adminFilter, tasksBase]);

  // После асинхронной записи используем текущие фильтры, а не значения при её начале.
  const latestLoad = useRef(load);
  useEffect(() => { latestLoad.current = load; }, [load]);

  // Теги для назначения и для фильтрации — разные серверные справочники.
  const reloadTags = useCallback(async () => {
    const request = ++tagRequest.current;
    try {
      const [assignable, visible] = adminArea ? await api('/admin/tags').then(items=>[items,items]) : await Promise.all([api('/tags?scope=ASSIGNABLE'),api('/tags?scope=VISIBLE')]);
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
  }, [adminArea]);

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
      await updateTask(task.id, {status: nextStatus},tasksBase);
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
      const full = action === 'edit' ? await api(tasksBase + '/' + task.id) : null;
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
      const [full] = await Promise.all([api(tasksBase + '/' + id), latestLoad.current(), reloadTags()]);
      const role = full.members?.find(member => member.userId === user.id)?.role;
      if (user.role !== 'ADMIN' && !['owner', 'editor'].includes(role)) throw new Error('Нет прав редактировать эту задачу.');
      setTaskRoles(current => ({...current, [id]: role}));
      setEditor({task: full});
    } catch (err) {
      setSaveNotice(current => current?.id === id ? {...current, reopenError: err.message} : current);
    } finally { reopeningRequest.current = false; setReopeningSavedTask(false); }
  }

  async function save(values, { selectedTags, newTags, newMembers, dependencies, successors, initialBefore, initialAfter, orderedBefore, orderedAfter, memberChanges, ownerId }) {
    setError('');
    const { status: nextStatus, ...baseValues } = values;
    let saved = editor.task;
    const creating = !saved;
    const reopenFirst = Boolean(saved?.status==='completed' && nextStatus && nextStatus!=='completed');
    // Временный ID 0 используется только для проверки графа до создания задачи.
    const anchor = saved?.id ?? 0;
    const desiredEdges = relativeEdges(anchor, dependencies, successors, orderedBefore, orderedAfter);
    const removedEdges = relativeRemovals(anchor, initialBefore, initialAfter, dependencies, successors);
    let dependencyPlan = { additions: [], removals: [] };
    if (desiredEdges.length || removedEdges.length) {
      const list = await fetchTaskList(tasksBase);
      const current = saved ? await api(tasksBase + '/' + anchor) : {id: anchor, dependencies: []};
      dependencyPlan = planDependencyChanges([...list.tasks, current], desiredEdges, removedEdges);
      await checkDependencyPermissions(dependencyPlan, user, saved ? null : anchor);
    }
    try {
      if (saved) {
        if (Object.keys(baseValues).length || reopenFirst) await updateTask(saved.id, {...baseValues,...(reopenFirst?{status:nextStatus}:{})},tasksBase);
      } else {
        saved = await api(tasksBase, 'POST', adminArea?{...baseValues,ownerUserId:ownerId}:baseValues);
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
    if (reopenFirst) setStatusFeedback({id:saved.id,message:'Статус сохранён.',success:true});
    else if (nextStatus && nextStatus !== saved.status) {
      if (nextStatus === 'completed' && !links.ok) problems.push('Статус не изменён: сначала проверьте несохранённые связи.');
      else {
        const result = await attempt('Изменение статуса', () => updateTask(saved.id, { status: nextStatus },tasksBase));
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
    <header className="row heading"><strong>Taskflow</strong><span>{user.username}{adminArea?' · Администратор':''}</span><button className="secondary" onClick={onLogout}>Выйти</button></header>
    {adminArea ? <AdminNavigation tab="adminTasks" onTabChange={onTabChange}/> : (allTasks.length > 0 || tab !== 'tasks' || user.role === 'ADMIN') && <nav aria-label="Разделы" className="row">{Object.entries({ tasks: 'Задачи', plan: 'Рекомендуемый порядок', top: 'Высший приоритет', stats: 'Статистика', tags: 'Теги' }).map(([key, title]) =>
      <button key={key} aria-pressed={tab === key} className={tab === key ? '' : 'secondary'} onClick={() => onTabChange(key)}>{title}</button>)}{user.role==='ADMIN' && <button className="secondary" onClick={()=>onTabChange('admin')}>Администрирование</button>}</nav>}
    {adminArea&&directoryError&&<div className="row"><p role="alert">{directoryError}</p><button type="button" className="secondary" onClick={()=>setDirectoryRevision(n=>n+1)}>Загрузить пользователей</button></div>}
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
        <h1>{adminArea?'В системе пока нет задач':'У вас пока нет задач'}</h1><p>Создайте задачу или загрузите задачи из файла.</p>
        <div className="row empty-actions"><button disabled={reopeningSavedTask || (adminArea && !directory)} onClick={() => setEditor({ task: null })}>+ Добавить задачу</button><ImportTasks admin={adminArea} directory={directory} onImported={refreshImported} /></div>
<<<<<<< Updated upstream
      </section> : <section className="panel task-tools" aria-labelledby="tasks-heading">
=======
      </section> : <section className={"panel task-tools"+(adminUserId != null ? " admin-timing-panel" : "")} aria-labelledby="tasks-heading">
>>>>>>> Stashed changes
        <div className="row heading task-tools-header">
          <h1 id="tasks-heading">{adminArea?'Все задачи':'Задачи'} <span className="task-total" aria-label={'Всего задач: '+allTasks.length} title="Всего задач">{allTasks.length}</span></h1>
          <div className="row task-tools-actions">
            <ImportTasks admin={adminArea} directory={directory} onImported={refreshImported} compact />
            <button type="button" disabled={reopeningSavedTask || (adminArea && !directory)} onClick={() => setEditor({ task: null })}>+ Новая задача</button>
          </div>
        </div>
        {adminArea&&<details className="admin-user-multi"><summary>Участники задачи <span>{adminFilter.length ? 'Выбрано: '+adminFilter.length : 'Все пользователи'}</span></summary><div className="admin-user-picker"><input type="search" value={adminFilterQuery} onChange={e=>setAdminFilterQuery(e.target.value)} placeholder="Поиск по логину" aria-label="Поиск по списку пользователей"/><div className="row"><button type="button" className="secondary" onClick={()=>setAdminFilter([])}>Все пользователи</button>{adminFilter.length>0&&<small>Выбрано: {adminFilter.length}</small>}</div><div className="admin-user-options">{(directory||[]).filter(item=>adminFilter.includes(String(item.id))||item.username.toLowerCase().includes(adminFilterQuery.trim().toLowerCase())).map(item=><label className="check-option" key={item.id}><input type="checkbox" checked={adminFilter.includes(String(item.id))} onChange={e=>setAdminFilter(ids=>e.target.checked?[...new Set([...ids,String(item.id)])]:ids.filter(id=>id!==String(item.id)))}/><span>{item.username}</span></label>)}</div></div></details>}
        <section className="task-search" aria-labelledby="search-heading">
            <h2 id="search-heading">Поиск задач</h2>
            <div className="task-search-field"><svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round"><circle cx="10.8" cy="10.8" r="6.8"/><path d="m16 16 4.5 4.5"/></svg>
            <input type="search" maxLength={255} aria-label="Поиск по названию" placeholder="Введите название задачи…"
              value={query} onChange={event => { if (event.target.value === query) return; loadController.current?.abort(); requestNumber.current += 1; setListLoading(true); setQuery(event.target.value); }} /></div>
<<<<<<< Updated upstream
            <div className="task-search-info"><small>{listLoading ? 'Поиск и загрузка…' : listLoadError ? 'Не удалось обновить результаты' : `Найдено: ${tasks.length} из ${allTasks.length}`}</small></div>
=======
            {(listLoading || listLoadError || (adminUserId != null && query.trim() && Number.isFinite(timings?.search))) && <div className="task-search-info">{(listLoading||listLoadError)&&<small>{listLoading ? 'Поиск и загрузка…' : 'Не удалось обновить результаты'}</small>}{adminUserId != null && !listLoading && !listLoadError && query.trim() && <ExecutionTime label="Время поиска" value={timings?.search}/>}</div>}
>>>>>>> Stashed changes
          </section>
        <section className="task-tools-disclosure">
          <button type="button" className="secondary task-controls-toggle" aria-expanded={controlsOpen} aria-controls="task-tools-controls" onClick={() => setControlsOpen(value => !value)}>
            <span className="controls-label">Фильтры и сортировка</span>
            <svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><path d="m6 9 6 6 6-6"/></svg>
          </button>
          <div id="task-tools-controls" hidden={!controlsOpen}>
        <div className="task-tools-grid task-tools-controls">
          <section className="task-tool" aria-labelledby="filters-heading">
            <h2 id="filters-heading">Фильтры</h2>
            <div className="task-filter-grid filter-pills">
              <label className={status ? 'filter-active' : undefined}>Статус
                <select value={status} onChange={event => setStatus(event.target.value)}>
                  <option value="">Все статусы</option>
                  {Object.entries(statuses).map(([key, title]) => <option key={key} value={key}>{title}</option>)}
                </select>
              </label>
              <label className={priority !== '' ? 'filter-active' : undefined}>Приоритет
                <select value={priority} onChange={event => setPriority(event.target.value)}>
                  <option value="">Все приоритеты</option>
                  {Array.from({ length: 11 }, (_, n) => <option key={n} value={n}>{n}</option>)}
                </select>
              </label>
              <label className={tagFilter ? 'filter-active' : undefined}>Тег<select value={tagFilter} onChange={event => setTagFilter(event.target.value)}>
                <option value="">Все теги</option>
                {tagFilter && !visibleTags.some(tag => String(tag.id) === tagFilter) && <option value={tagFilter}>Выбранный тег (недоступен)</option>}
                {filterAssignableTags.length > 0 && <optgroup label="Доступные для назначения">{filterAssignableTags.map(tag => <option key={tag.id} value={tag.id}>{tag.name}{adminArea&&tag.ownerUsername?' · '+tag.ownerUsername:''}</option>)}</optgroup>}
                {filterSharedTags.length > 0 && <optgroup label="Теги совместных задач">{filterSharedTags.map(tag => <option key={tag.id} value={tag.id}>{tag.name}{adminArea&&tag.ownerUsername?' · '+tag.ownerUsername:''}</option>)}</optgroup>}
              </select></label>
              <label className={deadlineFrom ? 'filter-active' : undefined}>Срок от<input type="date" value={deadlineFrom} onChange={event => setDeadlineFrom(event.target.value)} /></label>
              <label className={deadlineTo ? 'filter-active' : undefined}>Срок до<input type="date" value={deadlineTo} onChange={event => setDeadlineTo(event.target.value)} /></label>
            </div>
            {(status || priority !== '' || deadlineFrom || deadlineTo || tagFilter) && <button type="button" className="secondary task-filter-reset"
              onClick={() => { setStatus(''); setPriority(''); setDeadlineFrom(''); setDeadlineTo(''); setTagFilter(''); }}>Сбросить фильтры</button>}
            {invalidDateRange && <p role="alert">Начальная дата позже конечной. Фильтр по сроку пока не применяется.</p>}
          </section>
          <section className="task-tool" aria-labelledby="sort-heading">
            <h2 id="sort-heading">Сортировка</h2>
            <div className="sort-choices" role="group" aria-label="Поле сортировки">{[['','Без сортировки'],['PRIORITY','По приоритету'],['DEADLINE','По сроку'],['NAME','По названию'],['CREATED_AT','По дате создания'],['TAGS','По тегам']].map(([value,label])=><button type="button" key={value} className="secondary sort-choice" aria-pressed={sort===value} onClick={()=>setSort(value)}>{label}</button>)}</div>
            {sort && <label>Направление<select value={direction} onChange={event => setDirection(event.target.value)}><option value="ASC">По возрастанию</option><option value="DESC">По убыванию</option></select></label>}
            {serverSortFields.has(sort) && adminUserId != null && <label>Алгоритм
              <select value={sortAlgorithm} onChange={event => setSortAlgorithm(event.target.value)}>
                {['MERGE', 'QUICK', 'INSERTION'].map(key => <option key={key} value={key}>{algorithms[key]}</option>)}
              </select>
            </label>}
          </section>
        </div>
<<<<<<< Updated upstream
          </div>
        </section>
        {adminUserId != null && Number.isFinite(timings?.list) && <div className="row">
          <ExecutionTime label={timings.listLabel} value={timings.list} />
          
        </div>}
=======
        {adminUserId != null && !listLoading && !listLoadError && timings && <div className="admin-measurements stack">
          <div className="row"><ExecutionTime label="Время запроса списка" value={timings.request}/>{sort && !serverSortFields.has(sort) && <small>Это поле сортируется в браузере; серверные алгоритмы неприменимы.</small>}</div>
          {serverSortFields.has(sort) && sortAlgorithm === 'COMPARE' && <AlgorithmComparison key={JSON.stringify([timings.params,sortAlgorithm,dataRevision])} path="/admin/tasks" params={adminArea?timings.params:new URLSearchParams({...Object.fromEntries(new URLSearchParams(timings.params)),userIds:String(adminUserId),...(query.trim()?{query}: {})}).toString()} kinds={['MERGE','QUICK','INSERTION']} />}
        </div>}
          </div>
        </section>
>>>>>>> Stashed changes
      </section>}
      {editor && <TaskForm key={editor.task?.id || 'new'} task={editor.task} adminCreate={adminArea} initialOwnerId={adminFilter.length===1?Number(adminFilter[0]):user.id} tags={assignableTags} directory={directory} user={user} allTasks={allTasks} onSave={save} onCancel={() => setEditor(null)} />}
      {listReady && !listLoading && listLoadError && <section className="panel stack"><p role="alert">Не удалось загрузить список задач: {listLoadError}</p><button type="button" className="secondary" onClick={() => load().catch(() => {})}>Повторить загрузку</button></section>}
      {listReady && !listLoading && !listLoadError && allTasks.length > 0 && !tasks.length && <p className="panel">По выбранным условиям задачи не найдены.</p>}
      <div className="task-results stack" aria-busy={listLoading}>
      {(listLoadError ? [] : tasks).map(task => {
        const expanded = details?.id === task.id;
        const role = expanded ? details.members.find(member => member.userId === user.id)?.role : taskRoles[task.id] ?? task.currentUserRole;
        return <article className="panel stack task-card" key={task.id}>
          <TaskLinkDisclosure task={task} allTasks={allTasks}>
            <div className="row task-card-heading">
              <div className="task-title-deadline"><div className="task-name-edit"><h2 className="task-name">{task.name}</h2>{(user.role === 'ADMIN' || role !== 'viewer') && <button type="button" className="secondary edit-icon" title="Изменить задачу" aria-label={'Изменить задачу «'+task.name+'»'} disabled={busy || checkingPermission !== null} onClick={()=>runCardAction(task,'edit')}><svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round"><path d="m14 5 5 5M4 20l5-1 12-12-5-5L4 14z"/></svg></button>}</div><small className="task-deadline">{task.deadline ? 'Срок: ' + new Date(task.deadline).toLocaleString('ru-RU', {year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit'}) : 'Без срока'}</small></div>{adminArea&&<small className="task-owner">Владелец: {task.owner?.username||'—'}</small>}

              {task.memberCount>1&&<MembersDisclosure task={task} revision={dataRevision}/>}
              {task.memberCount > 1 && roleLabels[role] && <span className="task-role">{roleLabels[role]}</span>}
            </div>
          </TaskLinkDisclosure>
          <div className="row task-card-meta">
            <TaskStatusPicker task={task} onChange={changeTaskStatus} disabled={busy || statusChanging !== null || checkingPermission !== null} readOnly={user.role !== 'ADMIN' && role === 'viewer'}/>
            <span className="task-role">Приоритет {task.priority}</span><DurationLabel task={task}/>
            <button type="button" className="danger-action card-delete" disabled={busy || checkingPermission !== null || (user.role !== 'ADMIN' && (role === 'viewer' || role === 'editor'))} title={user.role !== 'ADMIN' && (role === 'viewer' || role === 'editor') ? 'Удалить задачу может только владелец' : 'Удалить задачу'} onClick={()=>runCardAction(task,'delete')}>Удалить</button>
            {statusFeedback?.id === task.id && <p role={statusFeedback.error ? 'alert' : 'status'} className="status-feedback">
              {statusFeedback.message}
            </p>}
          </div>

          {task.tags.length > 0 && <div className="row task-card-tags">{task.tags.map(tag => <span className="tag" key={tag.id}>{tag.name}</span>)}</div>}
          <TaskDescription taskId={task.id} revision={dataRevision}>
            {(user.role === 'ADMIN' || role !== 'viewer') && <><button type="button" className="secondary link-action" disabled={busy || checkingPermission !== null}
              onClick={() => runCardAction(task, 'link')}>↗ Связать</button>
            </>}
          </TaskDescription>

          {checkingPermission === task.id && <p role="status">Проверяю права…</p>}
          {permissionFeedback?.id === task.id && <p role="alert">{permissionFeedback.message}</p>}
        </article>;
      })}</div>
    </>}
    {deleteTask && <ConfirmDialog title="Удаление задачи" message={'Удалить задачу «' + deleteTask.name + '»? Это действие нельзя отменить.'} onClose={() => setDeleteTask(null)} onConfirm={async () => { await api(tasksBase + '/' + deleteTask.id, 'DELETE'); if (String(routeTaskId) === String(deleteTask.id)) closeDetails(); await refreshAfterMutation('Задача удалена.'); }} />}
    {linkTask && <LinkDialog task={linkTask} allTasks={allTasks} user={user} adminArea={adminArea}
      onClose={() => { setLinkTask(null); refreshAfterMutation('Окно связывания закрыто.', false, false); }} onLinked={refreshAfterLink} />}
  </main>;
}

function useAdminResource(path, revision=0) {
  const [data,setData] = useState(null), [error,setError] = useState('');
  const [reload,setReload] = useState(0);
  useEffect(()=>{
    const controller=new AbortController();setData(null);setError('');
    api(path,'GET',undefined,controller.signal).then(result=>{if(!controller.signal.aborted)setData(result);}).catch(err=>{if(!controller.signal.aborted)setError(err.message);});
    return ()=>controller.abort();
  },[path,revision,reload]);
  return {data,error,refresh:()=>setReload(n=>n+1)};
}
function ResourceStatus({resource}) {
  return resource.error ? <div className="row"><p role="alert">{resource.error}</p><button type="button" className="secondary" onClick={resource.refresh}>Повторить загрузку</button></div> : <p role="status">Загрузка…</p>;
}
function AdminUsers({user,onTabChange}) {
  const resource=useAdminResource('/admin/users');
  const [search,setSearch]=useState(''), [create,setCreate]=useState(false), [remove,setRemove]=useState(null), [busy,setBusy]=useState(false), [error,setError]=useState('');
  const rows=(resource.data||[]).filter(item=>item.username.toLowerCase().includes(search.trim().toLowerCase()));
  async function submit(event) {
    event.preventDefault();if(busy)return;
    const values=new FormData(event.currentTarget);setBusy(true);setError('');
    let created;
    try {created=await api('/admin/users','POST',{username:values.get('username').trim(),password:values.get('password')});if(!created?.id) {setCreate(false);resource.refresh();setError('Сервер не вернул идентификатор аккаунта. Проверьте список пользователей.');return;}if(values.get('role')==='ADMIN'&&created.role!=='ADMIN')await api('/admin/users/'+created.id+'/role','PUT',{role:'ADMIN'});setCreate(false);resource.refresh();}catch(err){if(created){setCreate(false);resource.refresh();setError('Аккаунт создан, но роль не изменена: '+err.message+'. Измените роль в таблице.');}else setError(err.message);}finally{setBusy(false);}
  }
  async function changeRole(item,role){if(busy||item.id===user.id||item.role===role)return;if(!window.confirm('Изменить роль пользователя «'+item.username+'» на «'+(role==='ADMIN'?'Администратор':'Пользователь')+'»?'))return;setBusy(true);setError('');try{await api('/admin/users/'+item.id+'/role','PUT',{role});resource.refresh();}catch(err){setError(err.message);}finally{setBusy(false);}}
  return <div className="stack"><div className="row heading"><h1>Пользователи</h1><button type="button" onClick={()=>{setCreate(v=>!v);setError('');}}>{create?'Закрыть форму':'+ Создать пользователя'}</button></div>
    {create&&<form className="box stack" onSubmit={submit}><div className="admin-fields"><label>Логин<input name="username" maxLength={50} required autoComplete="off"/></label><label>Пароль<input name="password" type="password" minLength={8} maxLength={32} required autoComplete="new-password"/></label><label>Роль<select name="role" defaultValue="USER"><option value="USER">Пользователь</option><option value="ADMIN">Администратор</option></select></label></div><small>8–32 символа: английские буквы обоих регистров, цифра и спецсимвол; без пробелов.</small>{error&&<p role="alert">{error}</p>}<div className="row"><button disabled={busy}>{busy?'Создаю…':'Создать'}</button></div></form>}
    {!create&&error&&<p role="alert">{error}</p>}
    <input type="search" maxLength={50} aria-label="Поиск пользователей" placeholder="Поиск по логину" value={search} onChange={e=>setSearch(e.target.value)}/>
    {resource.data===null?<ResourceStatus resource={resource}/>:<><small>Найдено: {rows.length} из {resource.data.length}</small><div className="admin-table-wrap"><table className="admin-table"><thead><tr><th>Логин</th><th>ID</th><th>Роль</th><th>Действия</th></tr></thead><tbody>{rows.map(item=><tr key={item.id}><td><strong>{item.username}</strong>{item.id===user.id&&<small> · Вы</small>}</td><td>{item.id}</td><td><select aria-label={'Роль пользователя '+item.username} value={item.role} disabled={busy||item.id===user.id} onChange={e=>changeRole(item,e.target.value)}><option value="USER">Пользователь</option><option value="ADMIN">Администратор</option></select></td><td><div className="row"><button type="button" className="secondary" onClick={()=>onTabChange('adminTasks',item.id)}>Задачи</button><button type="button" className="danger-action" disabled={item.id===user.id} title={item.id===user.id?'Нельзя удалить текущий аккаунт из интерфейса':undefined} onClick={()=>setRemove(item)}>Удалить</button></div></td></tr>)}</tbody></table></div>{!rows.length&&<p>Пользователи не найдены.</p>}</>}
    {remove&&<ConfirmDialog title="Удаление пользователя" message={'Удалить аккаунт «'+remove.username+'»? Личные теги и данные аккаунта будут удалены. Если у пользователя есть задачи или участие в чужих задачах, сервер может запретить удаление. Действие необратимо.'} onClose={()=>setRemove(null)} onConfirm={async()=>{try{await api('/admin/users/'+remove.id,'DELETE');resource.refresh();}catch(err){if(err.status===409)throw new Error('Пользователь связан с задачами. Сначала удалите принадлежащие ему тестовые задачи или снимите участие.');throw err;}}}/>}
  </div>;
}

function AdminTags(){
  const resource=useAdminResource('/admin/tags');const [query,setQuery]=useState(''),[scope,setScope]=useState('all');
  const rows=(resource.data||[]).filter(tag=>(scope==='all'||(scope==='system'?isSystemTag(tag):!isSystemTag(tag)))&&[tag.name,tag.ownerUsername||'Системный'].some(value=>value.toLocaleLowerCase('ru').includes(query.trim().toLocaleLowerCase('ru'))));
  return <div className="stack"><h1>Все теги</h1><div className="admin-fields"><input type="search" aria-label="Поиск по тегу или владельцу" placeholder="Название или владелец" value={query} onChange={e=>setQuery(e.target.value)}/><select aria-label="Тип тега" value={scope} onChange={e=>setScope(e.target.value)}><option value="all">Все теги</option><option value="system">Системные</option><option value="personal">Пользовательские</option></select></div>{resource.data===null?<ResourceStatus resource={resource}/>:<><small>Найдено: {rows.length} из {resource.data.length}</small><div className="admin-table-wrap"><table className="admin-table"><thead><tr><th>Тег</th><th>Владелец</th><th>Тип</th></tr></thead><tbody>{rows.map(tag=><tr key={tag.id}><td><span className="tag">{tag.name}</span></td><td>{tag.ownerUsername||'—'}</td><td>{isSystemTag(tag)?'Системный · неизменяемый':'Пользовательский'}</td></tr>)}</tbody></table></div>{!rows.length&&<p>Теги не найдены.</p>}</>}<small>Общий справочник доступен для просмотра. Собственные теги можно изменить во вкладке «Теги» личного кабинета.</small></div>;
}
function AdminStatistics(){
  const resource=useAdminResource('/admin/statistics');
  return <div className="stack"><div className="row heading"><h1>Общая статистика</h1><button type="button" className="secondary" onClick={resource.refresh}>Обновить</button></div>{resource.data===null?<ResourceStatus resource={resource}/>:<><dl className="statistics-summary"><div><dt>Пользователи</dt><dd>{resource.data.users}</dd></div></dl><TaskStatistics data={resource.data.tasks}/></>}</div>;
}

<<<<<<< Updated upstream
=======
function AlgorithmComparison({path, params, kinds}) {
  const [rows,setRows]=useState([]), [busy,setBusy]=useState(false);
  const active=useRef(null);
  useEffect(()=>{compare();return ()=>{active.current?.abort();active.current=null;};},[]);
  async function compare(){
    if(active.current)return;
    const controller=new AbortController();active.current=controller;setRows([]);setBusy(true);
    try {
      for(const kind of kinds){
        const query=new URLSearchParams(params);query.set('algorithm',kind);
        try {
          const result=await fetchTaskList(path+'?'+query,controller.signal);
          if(controller.signal.aborted)return;
          setRows(old=>[...old,{kind,time:result.executionTimeMs,count:result.tasks.length}]);
        } catch(err){if(controller.signal.aborted)return;setRows(old=>[...old,{kind,error:err.message}]);}
      }
    } finally {if(!controller.signal.aborted){active.current=null;setBusy(false);}}
  }
  return <section className="admin-comparison stack"><div className="row heading"><strong>Сравнение алгоритмов <HelpTip text="Один последовательный запуск каждого алгоритма на одинаковых параметрах. Время алгоритма возвращает сервер; результаты могут меняться между запусками."/></strong><small role="status">{busy?'Сравниваю…':'Результаты сравнения'}</small></div>{rows.length>0&&<div className="admin-comparison-scroll"><table className="admin-comparison-table"><thead><tr><th>Алгоритм</th><th>Задач</th><th>Время, мс</th></tr></thead><tbody>{rows.map(row=><tr key={row.kind}><td>{algorithms[row.kind]}</td><td>{row.count??'—'}</td><td>{row.error?<span role="alert">{row.error}</span>:Number.isFinite(row.time)?<div className="comparison-value"><strong>{milliseconds.format(row.time)}</strong><span className="comparison-track" aria-hidden="true"><span style={{width:Math.max(0,row.time)/Math.max(0.000001,...rows.map(item=>Number.isFinite(item.time)?item.time:0))*100+'%'}}/></span></div>:'Нет замера'}</td></tr>)}</tbody></table></div>}</section>;
}
>>>>>>> Stashed changes
function AdminAlgorithms(){
  const resource=useAdminResource('/admin/settings/algorithms');
  const [draft,setDraft]=useState(null),[busy,setBusy]=useState(false),[notice,setNotice]=useState(''),[error,setError]=useState('');
  useEffect(()=>{if(resource.data)setDraft(resource.data);},[resource.data]);
  async function submit(e){e.preventDefault();if(!draft||busy)return;setBusy(true);setError('');setNotice('');try{await api('/admin/settings/algorithms','PUT',{sortAlgorithm:draft.sortAlgorithm,topNAlgorithm:draft.topNAlgorithm});setNotice('Настройки сохранены. Следующие запросы обычных пользователей используют выбранные алгоритмы.');resource.refresh();}catch(err){setError(err.message);}finally{setBusy(false);}}
<<<<<<< Updated upstream
  return <div className="stack"><h1>Алгоритмы</h1><p>Общие настройки для обычных пользователей. Административные замеры используют отдельный выбор алгоритма.</p>{resource.data===null||!draft?<ResourceStatus resource={resource}/>:<form className="box stack" onSubmit={submit}><div className="admin-fields"><label>Сортировка задач<select value={draft.sortAlgorithm} onChange={e=>setDraft(old=>({...old,sortAlgorithm:e.target.value}))}>{['MERGE','QUICK','INSERTION'].map(key=><option value={key} key={key}>{algorithms[key]}</option>)}</select></label><label>Высший приоритет<select value={draft.topNAlgorithm} onChange={e=>setDraft(old=>({...old,topNAlgorithm:e.target.value}))}>{Object.entries(algorithms).map(([key,name])=><option value={key} key={key}>{name}</option>)}</select></label></div><div className="row"><button disabled={busy}>{busy?'Сохраняю…':'Сохранить настройки'}</button><button type="button" className="secondary" disabled={busy} onClick={()=>{setDraft(resource.data);setNotice('');setError('');}}>Сбросить изменения</button></div></form>}{notice&&<p role="status">{notice}</p>}{error&&<p role="alert">{error}</p>}</div>;
}
function AdminTop(){
  const users=useAdminResource('/admin/users');
  const [owner,setOwner]=useState(''),[algorithm,setAlgorithm]=useState('BST'),[count,setCount]=useState('5');
  const [request,setRequest]=useState({owner:'',algorithm:'BST',count:5,revision:0});
  const params=new URLSearchParams({n:String(request.count),algorithm:request.algorithm});if(request.owner)params.set('userId',request.owner);
  const resource=useAdminResource('/admin/tasks/top-priority?'+params,request.revision);
  return <div className="stack"><h1>Высший приоритет</h1><form className="box stack" onSubmit={e=>{e.preventDefault();setRequest(old=>({owner,algorithm,count:Number(count),revision:old.revision+1}));}}><div className="admin-fields"><label>Участник задачи<select value={owner} onChange={e=>setOwner(e.target.value)}><option value="">Все пользователи</option>{(users.data||[]).map(item=><option key={item.id} value={item.id}>{item.username}</option>)}</select></label><label>Алгоритм<select value={algorithm} onChange={e=>setAlgorithm(e.target.value)}>{Object.entries(algorithms).map(([key,name])=><option key={key} value={key}>{name}</option>)}</select></label><label>Количество задач<input type="number" min="1" max="2147483647" step="1" required value={count} onChange={e=>setCount(e.target.value)}/></label></div>{users.error&&<ResourceStatus resource={users}/>}<div className="row"><button>Рассчитать</button><HelpTip text="Выбор алгоритма в этом разделе не меняет общие настройки. Время измеряет сервер, без загрузки данных из БД."/></div></form>{resource.data===null?<ResourceStatus resource={resource}/>:<><div className="row"><ExecutionTime label={algorithms[request.algorithm]} value={resource.data.executionTimeMs}/><small>Найдено: {resource.data.result.length}</small></div><TaskRanking tasks={resource.data.result} allTasks={[]} showLinks={false} showOwner dataRevision={request.revision}/></>}</div>;
}

=======
  return <div className="stack"><h1>Алгоритмы</h1><p>Общие настройки для обычных пользователей.</p>{resource.data===null||!draft?<ResourceStatus resource={resource}/>:<form className="box stack" onSubmit={submit}><div className="admin-fields"><label>Сортировка задач<select value={draft.sortAlgorithm} onChange={e=>setDraft(old=>({...old,sortAlgorithm:e.target.value}))}>{['MERGE','QUICK','INSERTION'].map(key=><option value={key} key={key}>{algorithms[key]}</option>)}</select></label><label>Высший приоритет<select value={draft.topNAlgorithm} onChange={e=>setDraft(old=>({...old,topNAlgorithm:e.target.value}))}>{Object.entries(algorithms).map(([key,name])=><option value={key} key={key}>{name}</option>)}</select></label></div><div className="row"><button disabled={busy}>{busy?'Сохраняю…':'Сохранить настройки'}</button><button type="button" className="secondary" disabled={busy} onClick={()=>{setDraft(resource.data);setNotice('');setError('');}}>Сбросить изменения</button></div></form>}{notice&&<p role="status">{notice}</p>}{error&&<p role="alert">{error}</p>}</div>;
}
>>>>>>> Stashed changes
function AdminConsole({user,tab,onTabChange,onLogout}) {
  return <main className="workspace stack admin-workspace"><header className="row heading"><strong>Taskflow</strong><span>{user.username} · Администратор</span><button className="secondary" onClick={onLogout}>Выйти</button></header><AdminNavigation tab={tab} onTabChange={onTabChange}/><section className="panel stack">{tab==='adminUsers'?<AdminUsers user={user} onTabChange={onTabChange}/>:tab==='adminTags'?<AdminTags/>:tab==='adminStats'?<AdminStatistics/>:tab==='adminAlgorithms'?<AdminAlgorithms/>:<><h1>{tab==='admin'?'Администрирование':adminTitles[tab]}</h1>{tab==='admin'?<div className="admin-dashboard">{[['adminUsers','Аккаунты и доступ'],['adminTasks','Задачи всей системы'],['adminTags','Теги и их владельцы'],['adminStats','Показатели системы'],['adminAlgorithms','Общие настройки алгоритмов']].map(([key,description])=><button type="button" className="secondary admin-tile" key={key} onClick={()=>onTabChange(key)}><strong>{adminTitles[key]}</strong><small>{description}</small><span aria-hidden="true">→</span></button>)}</div>:null}</>}</section></main>;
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

  const page = resolvePage(pathname, user);
  const adminPage = user?.role==='ADMIN' ? adminPageKey(page) : null;
  const changeTab = (key,id) => navigate(key==='adminTasks' && id ? adminPaths.adminTasks+'/'+id : adminPaths[key] || workspacePaths[key] || workspacePaths.tasks);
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
      ? adminPage==='adminTasks' ? <Workspace key={'admin-tasks-'+page} user={user} onLogout={logout} tab="tasks" adminArea initialAdminUserId={page.match(/^\/admin\/tasks\/([1-9]\d*)$/)?.[1]||''} onTabChange={changeTab} onTaskRoute={()=>{}}/> : adminPage ? <AdminConsole key={adminPage} user={user} tab={adminPage} onTabChange={changeTab} onLogout={logout}/> : <Workspace key={user.id} user={user} onLogout={logout}
          tab={Object.keys(workspacePaths).find(key => workspacePaths[key] === page) || 'tasks'}
          routeTaskId={page.match(/^\/tasks\/([1-9]\d*)$/)?.[1]}
          onTaskRoute={id => navigate(id ? workspacePaths.tasks + '/' + id : workspacePaths.tasks)}
          onTabChange={changeTab} />
      : <Auth register={page === '/register'}
          onSwitch={(register, replace) => navigate(register ? '/register' : '/login', replace)}
          onLogin={account => { setError(''); setUser(account); }} />}
  </>;
}
