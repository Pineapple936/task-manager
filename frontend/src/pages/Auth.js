import { useState } from 'react';
import { api } from '../api/client';
import { BrandLogo } from '../components/common';
import { invalidCredentialsMessage } from '../utils/taskFields';

/** Формы входа и регистрации, клиентская проверка и передача аккаунта в App. */
export function Auth({ onLogin, register, onSwitch }) { // Объявляет компонент `Auth`; параметры в скобках передают ей исходные данные и обработчики.
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  // Проверяет форму, регистрирует аккаунт при необходимости и выполняет вход.
  async function submit(event) { // Объявляет функцию `submit`; параметры в скобках передают ей исходные данные и обработчики.
    event.preventDefault();
    const form = new FormData(event.currentTarget); // Инициализирует переменную `form`: создаёт контейнер полей для отправки формы или файла.
    const credentials = { username: form.get('username').trim(), password: form.get('password') };
    setError('');
    if (!register && (!credentials.username || !credentials.password.trim())) {
      setError(invalidCredentialsMessage);
      return;
    }
    if (
      register &&
      !/^(?=.*[a-z])(?=.*[A-Z])(?=.*[0-9])(?=.*[^A-Za-z0-9])[\x21-\x7E]{8,32}$/.test(
        credentials.password
      )
    ) {
      setError(
        'Пароль должен содержать 8–32 символа: большую и маленькую английские буквы, цифру и специальный символ. Без пробелов.'
      );
      return;
    }
    setBusy(true);
    let registered = false;
    try { // Начинает участок, ошибки которого обрабатываются в блоке catch.
      // Регистрация создаёт учётную запись. Сессию открывает отдельный запрос входа.
      if (register) {
        const account = await api('/auth/register', 'POST', credentials);
        registered = true;
        if (!account?.id || !account.username)
          throw new Error('Сервер не вернул данные созданного аккаунта.'); // Прерывает текущую операцию и передаёт вызывающему коду описанную ошибку.
      }
      onLogin(await api('/auth/login', 'POST', credentials));
    } catch (err) {
      const loginFailed = !register || registered;
      const invalidCredentials =
        loginFailed &&
        (err.status === 400 || err.status === 401 || err.code === 'INVALID_CREDENTIALS');
      const message = invalidCredentials ? invalidCredentialsMessage : err.message;
      if (registered) onSwitch(false, true);
      setError(registered ? 'Аккаунт создан. Попробуй войти вручную. ' + message : message);
    } finally {
      setBusy(false);
    }
  }

  // Ограничения создания учётной записи не применяются к форме входа.
  const usernameRules = register
    ? { required: true, maxLength: 50, pattern: '[A-Za-z0-9._\\-]+' }
    : {};
  const passwordRules = register ? { required: true, minLength: 8, maxLength: 32 } : {};

  return (
    <main className="auth">
      <form className="panel stack" onSubmit={submit} noValidate={!register}>
        <h1 className="pineapple-brand">
          <BrandLogo />
          <span>PineappleManager</span>
        </h1>
        <h2>{register ? 'Регистрация' : 'Вход'}</h2>
        <label>
          Логин
          <input name="username" autoComplete="username" {...usernameRules} />
        </label>
        <label>
          Пароль
          <input
            name="password"
            type="password"
            autoComplete={register ? 'new-password' : 'current-password'}
            {...passwordRules}
            aria-describedby={register ? 'registration-password-hint' : undefined}
          />
          {register && (
            <small id="registration-password-hint">
              8–32 символа: заглавная и строчная английские буквы, цифра и спецсимвол; без пробелов.
            </small>
          )}
        </label>
        {error && <p role="alert">{error}</p>}
        <button disabled={busy}>{register ? 'Создать аккаунт и войти' : 'Войти'}</button>
        <button
          disabled={busy}
          type="button"
          className="secondary"
          onClick={() => {
            setError('');
            onSwitch(!register);
          }}
        >
          {register ? 'Уже есть аккаунт' : 'Зарегистрироваться'}
        </button>
      </form>
    </main>
  );
}
