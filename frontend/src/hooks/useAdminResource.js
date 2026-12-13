import { useEffect, useState } from 'react';
import { api } from '../api/client';

/** Загружает административный ресурс с отменой запроса и повторным чтением. */
export function useAdminResource(path, revision = 0) { // Объявляет функцию `useAdminResource`; параметры в скобках передают ей исходные данные и обработчики.
  const [data, setData] = useState(null),
    [error, setError] = useState('');
  const [reload, setReload] = useState(0);
  useEffect(() => { // Регистрирует побочный эффект после отрисовки React; список зависимостей задаёт момент повторного запуска.
    const controller = new AbortController(); // Инициализирует переменную `controller`: создаёт объект для отмены устаревшего HTTP-запроса.
    setData(null);
    setError('');
    api(path, 'GET', undefined, controller.signal)
      .then((result) => {
        if (!controller.signal.aborted) setData(result); // Проверяет условие `!controller.signal.aborted`; следующий блок выполняется, только если результат проверки истинный.
      })
      .catch((err) => {
        if (!controller.signal.aborted) setError(err.message); // Проверяет условие `!controller.signal.aborted`; следующий блок выполняется, только если результат проверки истинный.
      });
    return () => controller.abort(); // Возвращает функцию очистки, которую React вызовет при удалении компонента или изменении зависимостей эффекта.
  }, [path, revision, reload]);
  return { data, error, refresh: () => setReload((n) => n + 1) };
}

/** Выводит состояние загрузки или ошибку с повторной попыткой. */
export function ResourceStatus({ resource }) { // Объявляет компонент `ResourceStatus`; параметры в скобках передают ей исходные данные и обработчики.
  return resource.error ? (
    <div className="row">
      <p role="alert">{resource.error}</p>
      <button type="button" className="secondary" onClick={resource.refresh}>
        Повторить загрузку
      </button>
    </div>
  ) : (
    <p role="status">Загрузка…</p>
  );
}
