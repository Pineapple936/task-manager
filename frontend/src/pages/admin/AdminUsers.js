import { useState } from 'react';
import { api } from '../../api/client';
import { ConfirmDialog } from '../../components/common';
import { ResourceStatus, useAdminResource } from '../../hooks/useAdminResource';

/** Управляет поиском, созданием, ролями и удалением аккаунтов. */
export function AdminUsers({ user, onTabChange }) { // Объявляет компонент `AdminUsers`; параметры в скобках передают ей исходные данные и обработчики.
  const resource = useAdminResource('/admin/users');
  const [search, setSearch] = useState(''),
    [create, setCreate] = useState(false),
    [remove, setRemove] = useState(null),
    [busy, setBusy] = useState(false),
    [error, setError] = useState('');
  const rows = (resource.data || []).filter((item) =>
    item.username.toLowerCase().includes(search.trim().toLowerCase())
  );
  // Создаёт аккаунт, затем при необходимости назначает роль администратора.
  async function submit(event) { // Объявляет функцию `submit`; параметры в скобках передают ей исходные данные и обработчики.
    event.preventDefault();
    if (busy) return;
    const values = new FormData(event.currentTarget); // Инициализирует переменную `values`: создаёт контейнер полей для отправки формы или файла.
    setBusy(true);
    setError('');
    let created;
    try { // Начинает участок, ошибки которого обрабатываются в блоке catch.
      created = await api('/admin/users', 'POST', {
        username: values.get('username').trim(),
        password: values.get('password'),
      });
      if (!created?.id) {
        setCreate(false);
        resource.refresh();
        setError('Сервер не вернул идентификатор аккаунта. Проверьте список пользователей.');
        return;
      }
      if (values.get('role') === 'ADMIN' && created.role !== 'ADMIN') // Проверяет условие `values.get'role' === 'ADMIN' && created.role !== 'ADMIN'`; следующий блок выполняется, только если результат проверки истинный.
        await api('/admin/users/' + created.id + '/role', 'PUT', { role: 'ADMIN' });
      setCreate(false);
      resource.refresh();
    } catch (err) {
      if (created) {
        setCreate(false);
        resource.refresh();
        setError(
          'Аккаунт создан, но роль не изменена: ' + err.message + '. Измените роль в таблице.'
        );
      } else setError(err.message);
    } finally {
      setBusy(false);
    }
  }
  // Подтверждает изменение роли и обновляет список аккаунтов.
  async function changeRole(item, role) { // Объявляет функцию `changeRole`; параметры в скобках передают ей исходные данные и обработчики.
    if (busy || item.id === user.id || item.role === role) return; // Проверяет условие `busy || item.id === user.id || item.role === role` и при его выполнении сразу завершает текущую операцию или компонент.
    if (
      !window.confirm(
        'Изменить роль пользователя «' +
          item.username +
          '» на «' +
          (role === 'ADMIN' ? 'Администратор' : 'Пользователь') +
          '»?'
      )
    )
      return;
    setBusy(true);
    setError('');
    try { // Начинает участок, ошибки которого обрабатываются в блоке catch.
      await api('/admin/users/' + item.id + '/role', 'PUT', { role });
      resource.refresh();
    } catch (err) {
      setError(err.message);
    } finally {
      setBusy(false);
    }
  }
  return (
    <div className="stack">
      <div className="row heading">
        <h1>
          Пользователи{' '}
          <span
            className="task-total"
            aria-label={'Показано пользователей: ' + rows.length}
            title="Показано пользователей"
          >
            {rows.length}
          </span>
        </h1>
        <button
          type="button"
          onClick={() => {
            setCreate((v) => !v);
            setError('');
          }}
        >
          {create ? 'Закрыть форму' : '+ Создать пользователя'}
        </button>
      </div>
      {create && (
        <form className="box stack" onSubmit={submit}>
          <div className="admin-fields">
            <label>
              Логин
              <input name="username" maxLength={50} required autoComplete="off" />
            </label>
            <label>
              Пароль
              <input
                name="password"
                type="password"
                minLength={8}
                maxLength={32}
                required
                autoComplete="new-password"
              />
            </label>
            <label>
              Роль
              <select name="role" defaultValue="USER">
                <option value="USER">Пользователь</option>
                <option value="ADMIN">Администратор</option>
              </select>
            </label>
          </div>
          <small>
            8–32 символа: английские буквы обоих регистров, цифра и спецсимвол; без пробелов.
          </small>
          {error && <p role="alert">{error}</p>}
          <div className="row">
            <button disabled={busy}>{busy ? 'Создаю…' : 'Создать'}</button>
          </div>
        </form>
      )}
      {!create && error && <p role="alert">{error}</p>}
      <input
        type="search"
        maxLength={50}
        aria-label="Поиск пользователей"
        placeholder="Поиск по логину"
        value={search}
        onChange={(e) => setSearch(e.target.value)}
      />
      {resource.data === null ? (
        <ResourceStatus resource={resource} />
      ) : (
        <>
          <div className="admin-table-wrap">
            <table className="admin-table">
              <thead>
                <tr>
                  <th>Логин</th>
                  <th>ID</th>
                  <th>Роль</th>
                  <th>Действия</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((item) => (
                  <tr key={item.id}>
                    <td>
                      <strong>{item.username}</strong>
                      {item.id === user.id && <small> · Вы</small>}
                    </td>
                    <td>{item.id}</td>
                    <td>
                      <select
                        aria-label={'Роль пользователя ' + item.username}
                        value={item.role}
                        disabled={busy || item.id === user.id}
                        onChange={(e) => changeRole(item, e.target.value)}
                      >
                        <option value="USER">Пользователь</option>
                        <option value="ADMIN">Администратор</option>
                      </select>
                    </td>
                    <td>
                      <div className="row">
                        <button
                          type="button"
                          className="secondary"
                          onClick={() => onTabChange('adminTasks', item.id)}
                        >
                          Задачи
                        </button>
                        <button
                          type="button"
                          className="danger-action"
                          disabled={item.id === user.id}
                          title={
                            item.id === user.id
                              ? 'Нельзя удалить текущий аккаунт из интерфейса'
                              : undefined
                          }
                          onClick={() => setRemove(item)}
                        >
                          Удалить
                        </button>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {!rows.length && <p>Пользователи не найдены.</p>}
        </>
      )}
      {remove && (
        <ConfirmDialog
          title="Удаление пользователя"
          message={
            'Удалить аккаунт «' +
            remove.username +
            '»? Личные теги и данные аккаунта будут удалены. Если у пользователя есть задачи или участие в чужих задачах, сервер может запретить удаление. Действие необратимо.'
          }
          onClose={() => setRemove(null)}
          onConfirm={async () => {
            try {
              await api('/admin/users/' + remove.id, 'DELETE');
              resource.refresh();
            } catch (err) {
              if (err.status === 409)
                throw new Error(
                  'Пользователь связан с задачами. Сначала удалите принадлежащие ему тестовые задачи или снимите участие.'
                );
              throw err;
            }
          }}
        />
      )}
    </div>
  );
}
