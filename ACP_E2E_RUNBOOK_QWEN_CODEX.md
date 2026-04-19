# ACP E2E Runbook: Qwen vs Codex

Этот файл нужен, чтобы прогонять один и тот же сценарий в одинаковых условиях.

Основной сценарий: [ACP_E2E_CONTRACT_SCENARIO.md](/Users/vladislav/projects/idea-ai/ACP_E2E_CONTRACT_SCENARIO.md)

## 1. Порядок прогона

1. Подготовить fixture проект по сценарию.
2. Прогнать все `P-01..P-11` на `Qwen`.
3. Вернуть fixture в исходное состояние.
4. Прогнать все `P-01..P-11` на `Codex`.
5. Сравнить статусы и расхождения.

Важно: не менять timeout/profile/debug-настройки между прогонами.

## 2. Шаблон отчета по каждому runner

```text
Runner: <qwen|codex>
Plugin build: <version/commit>
Runner version: <version/commit>
Date: <YYYY-MM-DD>

E2E-01: <PASS|FAIL|BLOCKED> - <notes>
E2E-02: <PASS|FAIL|BLOCKED> - <notes>
E2E-03: <PASS|FAIL|BLOCKED> - <notes>
E2E-04: <PASS|FAIL|BLOCKED> - <notes>
E2E-05: <PASS|FAIL|BLOCKED> - <notes>
E2E-06: <PASS|FAIL|BLOCKED> - <notes>
E2E-07: <PASS|FAIL|BLOCKED> - <notes>
E2E-08: <PASS|FAIL|BLOCKED> - <notes>
E2E-09: <PASS|FAIL|BLOCKED> - <notes>
E2E-10: <PASS|FAIL|BLOCKED> - <notes>
E2E-11: <PASS|FAIL|BLOCKED> - <notes>
```

## 3. Правила сравнения

- Если кейс `PASS` у обоих: ок.
- Если `PASS` у одного и `FAIL` у другого: фиксируем несовместимость runner semantics.
- Если `BLOCKED`: сначала устраняем инфраструктурную причину (настройка, недоступный бинарник, права).

## 4. Минимальный go/no-go для MVP

- Нет `FAIL` в `E2E-01..E2E-10` на целевом релизном runner.
- Нет критичных UX-блокеров в consent/cancel/error flow.
- Есть воспроизводимый отчет по обоим runner-ам.

