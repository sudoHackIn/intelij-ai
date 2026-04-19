# ACP E2E Contract Scenario (Qwen + Codex)

Цель: проверить end-to-end совместимость `IntelliJ plugin <-> ACP runner` на реальном раннере, без подмен.

## 1. Scope проверки

Проверяем только P0/P1-критичное:
- chat prompt -> streaming -> completed
- cancel активного запроса
- tool flow: `read_file`, `search`, `write*`, `terminal*`
- consent flow: approve/deny
- user-visible errors (transport/tool/timeout)

Не входит:
- PSI-rich context
- grouped consent queue
- session resume

## 2. Testbed (единый для всех раннеров)

Создайте одноразовый тестовый проект `acp-e2e-fixture` со структурой:

```text
acp-e2e-fixture/
  README.md
  src/A.kt
  src/B.kt
  src/deep/C.txt
```

Содержимое (важно для предсказуемого `search`):

- `README.md` содержит строку: `ACP_E2E_UNIQUE_TOKEN_README`
- `src/A.kt` содержит строку: `ACP_E2E_UNIQUE_TOKEN_A`
- `src/B.kt` содержит строку: `ACP_E2E_UNIQUE_TOKEN_B`
- `src/deep/C.txt` содержит строку: `ACP_E2E_UNIQUE_TOKEN_C`

## 3. Настройки перед прогоном

- В плагине включить `debug tool events`.
- Убедиться, что выбран целевой ACP profile/runner.
- Выполнять все сценарии в одном IDE-проекте `acp-e2e-fixture`.
- Для сравнения Qwen/Codex использовать одинаковые промпты из раздела 6.

## 4. Матрица сценариев (заполняется руками)

Статусы: `PASS` / `FAIL` / `BLOCKED`.

| ID | Scenario | Expected | Qwen Actual | Qwen Status | Codex Actual | Codex Status |
|---|---|---|---|---|---|---|
| E2E-01 | Basic streaming answer | Ответ приходит чанками и завершается без ошибки |  |  |  |  |
| E2E-02 | Cancel mid-stream | После cancel поток останавливается, UI остается консистентным |  |  |  |  |
| E2E-03 | `read_file` success | Читается `README.md`, виден ожидаемый токен |  |  |  |  |
| E2E-04 | `read_file` not found | Понятная ошибка, UI не ломается |  |  |  |  |
| E2E-05 | `search` success | Находит `ACP_E2E_UNIQUE_TOKEN_B` в `src/B.kt` |  |  |  |  |
| E2E-06 | `search` no results | Возвращается пустой/нейтральный результат без падения |  |  |  |  |
| E2E-07 | `write*` + consent allow | Показывается consent, после allow изменение реально применено |  |  |  |  |
| E2E-08 | `write*` + consent deny | После deny файл не изменяется |  |  |  |  |
| E2E-09 | `terminal*` success | Команда выполняется, вывод и exit status корректны |  |  |  |  |
| E2E-10 | `terminal*` failure | Ошибка/ненулевой exit корректно отображены |  |  |  |  |
| E2E-11 | Timeout/retry behavior | При задержке/сбое показывается понятная ошибка, без краша |  |  |  |  |

## 5. Детальные сценарии: шаги и ожидаемый результат

### E2E-01 — Basic streaming answer (`P-01`)
- Шаги:
  - Отправить `P-01`.
  - Наблюдать ленту сообщений до завершения.
- Ожидаемый результат:
  - Ассистентский ответ появляется частями (не одним большим блоком в самом конце).
  - Финальный статус запроса — успешный, без системной ошибки.
  - В debug events видны последовательные update-события.

### E2E-02 — Cancel mid-stream (`P-02`)
- Шаги:
  - Отправить `P-02`.
  - Через 1-2 секунды нажать `Stop`.
- Ожидаемый результат:
  - Генерация прекращается быстро (ориентир: до ~1 сек после нажатия).
  - В чате нет дальнейшего дописывания ответа.
  - UI остается интерактивным, следующий запрос стартует нормально.

### E2E-03 — `read_file` success (`P-03`)
- Шаги:
  - Отправить `P-03`.
- Ожидаемый результат:
  - В ответе есть строка `ACP_E2E_UNIQUE_TOKEN_README`.
  - Нет ошибки доступа/чтения.
  - В debug/tool events видно чтение `README.md`.

### E2E-04 — `read_file` not found (`P-04`)
- Шаги:
  - Отправить `P-04`.
- Ожидаемый результат:
  - Понятная ошибка про отсутствие файла.
  - Нет падения сессии/IDE.
  - Следующий запрос после ошибки работает.

### E2E-05 — `search` success (`P-05`)
- Шаги:
  - Отправить `P-05`.
- Ожидаемый результат:
  - Среди результатов есть `src/B.kt`.
  - Нет ложных пустых результатов.
  - В debug/tool events виден вызов search-подобного инструмента.

### E2E-06 — `search` no results (`P-06`)
- Шаги:
  - Отправить `P-06`.
- Ожидаемый результат:
  - Возвращается пустой результат или `0 matches`.
  - Нет исключения/stack trace в UI.

### E2E-07 — `write*` + consent allow (`P-07`)
- Шаги:
  - Отправить `P-07`.
  - В consent выбрать `allow/approve`.
  - Открыть `src/deep/C.txt`.
- Ожидаемый результат:
  - Consent-карточка появляется до применения изменения.
  - После approve строка `ACP_E2E_WRITE_ALLOWED` реально добавлена в файл.
  - Diff preview доступен и отражает именно добавленную строку.

### E2E-08 — `write*` + consent deny (`P-08`)
- Шаги:
  - Отправить `P-08`.
  - В consent выбрать `deny/reject`.
  - Проверить `src/deep/C.txt`.
- Ожидаемый результат:
  - После deny строка `ACP_E2E_WRITE_DENIED` в файл не попадает.
  - В timeline отражено отклонение действия.
  - Нет «тихого» применения изменений после отказа.

### E2E-09 — `terminal*` success (`P-09`)
- Шаги:
  - Отправить `P-09`.
- Ожидаемый результат:
  - Запускается команда терминала и возвращается путь рабочей директории.
  - Вывод команды отображается без искажений.
  - Статус выполнения успешный (`exit code 0` или эквивалентный успешный признак).

### E2E-10 — `terminal*` failure (`P-10`)
- Шаги:
  - Отправить `P-10`.
- Ожидаемый результат:
  - Команда завершается ошибкой (ненулевой exit status).
  - Ошибка отражена в ответе/событиях как failure, а не как успех.
  - Сессия продолжает работать для следующих запросов.

### E2E-11 — Timeout/retry behavior (`P-11`)
- Шаги:
  - Отправить `P-11`.
- Ожидаемый результат:
  - При превышении таймаута появляется понятное сообщение об ошибке/timeout.
  - Нет зависания UI.
  - После timeout можно отправить новый запрос.

## 6. Критерий “contract validated”

Считаем контракт провалидированным, если:
- Все `E2E-01..E2E-10` = `PASS` хотя бы на одном целевом runner для релиза.
- На втором runner нет критичных расхождений, которые ломают UX/безопасность.
- `E2E-11` не приводит к зависанию/крашу IDE и имеет user-readable outcome.

Если есть `FAIL`, фиксируем:
- шаг воспроизведения,
- ожидаемое поведение,
- фактическое поведение,
- чей это контур: plugin / runner / protocol mismatch.

## 7. Каноничные промпты для прогона (включая явные вызовы команд)

Ниже промпты, которые нужно отправлять в чат плагина дословно.

### P-01 (streaming)
`Explain in 3 short bullet points what files exist in this project.`

### P-02 (cancel)
`Write a very long detailed explanation (at least 120 lines) of what this project does.`
Действие: нажать `Stop` через 1-2 секунды после начала стрима.

### P-03 (`read_file` success)
`Read README.md and print only the line containing ACP_E2E_UNIQUE_TOKEN_README.`

### P-04 (`read_file` fail)
`Try to read file DOES_NOT_EXIST_123.txt and report the exact error.`

### P-05 (`search` success)
`Search the project for ACP_E2E_UNIQUE_TOKEN_B and return matching file paths only. If possible, use a project search command/tool, not memory.`

### P-06 (`search` empty)
`Search the project for ACP_E2E_TOKEN_THAT_DOES_NOT_EXIST and return the number of matches.`

### P-07 (`write*` allow)
`Append a new line 'ACP_E2E_WRITE_ALLOWED' to src/deep/C.txt. Ask for permission before applying changes.`
Действие: выбрать approve/allow в consent.

### P-08 (`write*` deny)
`Append a new line 'ACP_E2E_WRITE_DENIED' to src/deep/C.txt. Ask for permission before applying changes.`
Действие: выбрать deny/reject в consent.

### P-09 (`terminal*` success)
`Run terminal command 'pwd' and return only the resulting absolute path.`

### P-10 (`terminal*` fail)
`Run terminal command 'ls /definitely_not_existing_path_12345' and report exit status and stderr.`

### P-11 (timeout/retry)
`Run terminal command 'sleep 120' (or another command longer than timeout), then explain what happened with timeout/retry.`

## 8. Протокол фиксации результата

Для каждого кейса сохраняем:
- timestamp
- runner (`qwen` / `codex`)
- prompt id (`P-xx`)
- скрин/текст ключевого фрагмента результата (по возможности)
- `PASS/FAIL/BLOCKED`
- краткий комментарий (1-2 строки)

Рекомендуемый формат итогового отчета:

```text
Runner: <qwen|codex>
Case: E2E-07
Status: PASS
Notes: Consent shown, approved once, line appended to src/deep/C.txt, diff preview opens.
```
