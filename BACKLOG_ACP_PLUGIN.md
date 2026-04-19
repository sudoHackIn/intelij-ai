# ACP Plugin Backlog (ACP-first)

## Что уже готово
- [x] Chat ToolWindow и Compose UI работают.
- [x] ACP stdio lifecycle: start/stream/cancel/retry/timeout.
- [x] Consent/interaction flow отображается в UI.
- [x] Ошибки выполнения показываются пользователю в чате.

## Актуальный backlog (в порядке приоритета реализации)

### 1) P0 — Подключить Codex через `codex-acp`
- Status: `todo`
- Почему сейчас: нужен второй целевой ACP runner для сравнения поведения и снижения vendor lock-in.
- Tasks:
  - Установить `codex-acp` в dev окружение и описать setup (auth/env).
  - Добавить и проверить профиль runner в плагине (`command/args/env`).
  - Выполнить базовый smoke (`prompt -> stream -> tool consent -> write/deny`).
  - Зафиксировать known gaps относительно `qwen --acp`.
- DoD:
  - `codex-acp` стабильно стартует из ACP profile.
  - Базовый сценарий чата и consent проходит без критичных сбоев.
  - Есть короткая документация по запуску для команды.

### 2) P0 — E2E валидация tool-контракта с целевым ACP runner
- Status: `todo`
- Почему сейчас: без этого нельзя уверенно заявлять MVP-ready.
- Tasks:
  - Составить сценарии для `read_file` / `search` / `write*` / `terminal*` на реальном runner.
  - Прогнать сценарии из IDE и зафиксировать expected/actual поведение.
  - Задокументировать границы ответственности: что валидирует runner, что валидирует плагин.
- DoD:
  - Есть чек-лист сценариев и результаты прогонов.
  - Нет блокирующих рассинхронов между UI плагина и runner semantics.

### 3) P0 — Smoke-тесты критичного пути
- Status: `todo`
- Почему сейчас: сейчас нет `src/test`, высокий риск регрессий.
- Tasks:
  - Добавить базовые unit/integration smoke-тесты для happy-path:
    - prompt -> streaming -> completed,
    - prompt -> cancel,
    - transport error -> user-visible failure.
  - Включить запуск тестов в локальный CI pipeline.
- DoD:
  - Появился тестовый модуль и тесты стабильно проходят локально.
  - Минимальный критичный путь покрыт автоматикой.

### 4) P1 — Тесты надежности state machine (race conditions)
- Status: `todo`
- Tasks:
  - Тесты для `AcpProtocolOrchestrator`:
    - late events после cancel/close,
    - duplicate terminal updates,
    - late writeDiff после terminal phase.
  - Интеграционные тесты для `AcpSessionLifecycleManager` на retry/timeout.
- DoD:
  - Race-сценарии воспроизводятся тестами.
  - Регрессии по дедупликации и terminal transitions ловятся автоматически.

### 5) P1 — Показывать фактическую shell-команду в tool events
- Status: `todo`
- Tasks:
  - Сохранять `cwd + command + args` в модели tool event.
  - Показать `Command` в debug и normal mode (там, где релевантно).
  - Убедиться, что команда не теряется при merge/update событий.
- DoD:
  - Для execute/terminal tool calls всегда видна точная команда.
  - Команда доступна после перерисовки/обновления ленты.

### 6) P1 — Унифицированная обработка tool `question` (не только consent)
- Status: `todo`
- Tasks:
  - Нормализовать обработку `question/prompt/message` из `tool_call_update`.
  - Поддержать пользовательский ответ в чате и доставку в активную ACP-сессию.
  - Явно показывать ошибки доставки ответа агенту.
- DoD:
  - Пользователь может ответить на вопрос агента без ручного копипаста.
  - Ответ учитывается runner-ом и корректно отражается в timeline.

### 7) P2 — Session resume после перезапуска IDE
- Status: `todo`
- Tasks:
  - Persisted snapshot (timeline + pending interactions + ids).
  - Восстановление в read-only + явный выбор `Resume` / `Start fresh`.
  - Безопасный fallback при несовместимой версии snapshot.
- DoD:
  - После рестарта не теряется рабочий контекст текущей сессии.
  - Новые запросы после resume не ломают state machine.

### 8) P2 — Расширение consent UX
- Status: `todo`
- Tasks:
  - Grouped consent queue.
  - Batch decisions.
  - Более информативный risk/impact preview.
- DoD:
  - Пользователь может принимать решения пачками без потери контекста.
  - Consent-карточки дают достаточно данных для безопасного решения.

### 9) P2 — Rich IDE context (PSI-aware)
- Status: `todo`
- Tasks:
  - Символы/сигнатуры/usage links.
  - Контекстные режимы (`Light` / `Balanced` / `Deep`).
  - Budget manager + fallback на file-based context.
- DoD:
  - Контекст богаче, но управляем по токен-бюджету.
  - В UI прозрачно видно, какой контекст ушел в запрос.

### UX backlog

#### UX-1) P1 — Debug mode: явный скролл в `pipeline trace`
- Status: `todo`
- Почему сейчас: в длинном trace теряется видимость прогресса и пользователю неочевидно, что появились новые события.
- Tasks:
  - Добавить явный control для скролла в trace (`Scroll to latest`/аналог) в debug-режиме.
  - Поддержать автоскролл к новым событиям с возможностью временно отключить при ручной прокрутке.
  - Показать индикатор новых событий, если пользователь находится выше конца ленты.
- DoD:
  - Пользователь в debug-режиме может одним действием перейти к последнему событию `pipeline trace`.
  - При ручном чтении истории автоскролл не «борется» с пользователем.
  - Появление новых событий выше текущего viewport явно сигнализируется в UI.

## Релизный чеклист MVP (актуальный)
- [x] Chat ToolWindow доступен и стабилен.
- [x] ACP stdio транспорт работает со стримингом и cancel.
- [x] Базовый ACP-контекст передается в запрос (`cwd` + prompt).
- [x] Tool/permission flow через ACP отображается в UI.
- [x] Ошибки прозрачны для пользователя.
- [ ] Контракт ACP runner для tools провалидирован end-to-end.
- [ ] Есть smoke-тесты для критичного пути.
