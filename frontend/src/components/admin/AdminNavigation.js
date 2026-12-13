import { adminTitles } from '../../utils/routes';

/** Навигация по административным разделам и возврат к личным задачам. */
export function AdminNavigation({ tab, onTabChange }) { // Объявляет компонент `AdminNavigation`; параметры в скобках передают ей исходные данные и обработчики.
  return (
    <nav className="row admin-nav" aria-label="Администрирование">
      <button type="button" className="secondary" onClick={() => onTabChange('tasks')}>
        ← Мои задачи
      </button>
      {Object.entries(adminTitles).map(([key, title]) => (
        <button
          type="button"
          key={key}
          aria-pressed={tab === key}
          className={tab === key ? '' : 'secondary'}
          onClick={() => onTabChange(key)}
        >
          {title}
        </button>
      ))}
    </nav>
  );
}
