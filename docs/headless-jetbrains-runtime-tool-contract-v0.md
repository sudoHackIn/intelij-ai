# Headless JetBrains Runtime Tool Contract v0

## 1. Цель

Определить минимальный, безопасный и предсказуемый tool-layer для AI-агента внутри уже запущенной IDEA:

1. Что можно вызывать.
2. Какие данные передаются.
3. Какие lock/режимы IDE требуются.
4. Когда обязательно подтверждение пользователя.
5. Какой IntelliJ API стоит за каждым tool.

## 2. Общие принципы

1. Все read-only tools выполняются в `ReadAction`.
2. Все mutating tools выполняются только в `WriteCommandAction`.
3. Любой multi-file edit сначала проходит через preview (`dry_run=true`), затем apply.
4. Все long-running операции поддерживают `cancellationToken`.
5. Все ответы возвращают `requestId`, `toolVersion`, `durationMs`.
6. В `DumbMode` semantic tools либо деградируют, либо возвращают `INDEXING_IN_PROGRESS`.

## 3. Базовые типы контракта

## 3.1 Request envelope

```json
{
  "requestId": "uuid",
  "tool": "symbol.findUsages",
  "args": {},
  "context": {
    "projectId": "default",
    "sessionId": "agent-session-1",
    "cancellationToken": "token-123"
  }
}
```

## 3.2 Response envelope

```json
{
  "requestId": "uuid",
  "ok": true,
  "result": {},
  "error": null,
  "meta": {
    "toolVersion": "v0",
    "durationMs": 42
  }
}
```

## 3.3 Error model

```json
{
  "code": "INDEXING_IN_PROGRESS",
  "message": "Semantic index is not ready",
  "retryable": true,
  "details": {}
}
```

Коды v0:

1. `INVALID_ARGS`
2. `NOT_FOUND`
3. `INDEXING_IN_PROGRESS`
4. `READ_ONLY_VIOLATION`
5. `CONFIRMATION_REQUIRED`
6. `TIMEOUT`
7. `INTERNAL_ERROR`

## 4. Toolset v0

## 4.1 Read/Search

1. `fs.readFile`
Args: `path`, `maxBytes?`
2. `fs.listFiles`
Args: `root`, `glob?`, `limit?`
3. `text.search`
Args: `query`, `scope`, `regex?`, `caseSensitive?`, `limit?`
4. `symbol.search`
Args: `query`, `kind?`, `scope`, `limit?`

Backend API:

1. `VirtualFile`, `VfsUtilCore`, `FilenameIndex`
2. `PsiShortNamesCache`, `GotoSymbolModel2`-style symbol providers

Lock/safety:

1. `ReadAction`
2. Без подтверждения

## 4.2 Navigation/Semantics

1. `symbol.goToDeclaration`
Args: `file`, `offset`
2. `symbol.findUsages`
Args: `file`, `offset`, `scope`, `limit?`
3. `symbol.typeHierarchy`
Args: `file`, `offset`, `direction`, `depth?`
4. `symbol.callHierarchy`
Args: `file`, `offset`, `direction`, `depth?`

Backend API:

1. `PsiReference.resolve`
2. `FindUsagesHandler` / usage search infra
3. Type/call hierarchy providers

Lock/safety:

1. `ReadAction`
2. Если `DumbMode` и нет fallback: `INDEXING_IN_PROGRESS`

## 4.3 Diagnostics

1. `analysis.getFileProblems`
Args: `file`, `includeHints?`
2. `analysis.getModuleProblems`
Args: `module`, `maxFiles?`

Backend API:

1. Daemon highlighting pipeline (`DaemonCodeAnalyzer`)
2. Inspection results / problem descriptors

Lock/safety:

1. `ReadAction`
2. Без подтверждения

## 4.4 Editing

1. `edit.previewPatch`
Args: `changes[]`, `baseRevision?`
2. `edit.applyPatch`
Args: `changes[]`, `expectedFileVersions?`, `confirmToken`
3. `refactor.rename`
Args: `file`, `offset`, `newName`, `searchInComments?`, `searchTextOccurrences?`
4. `code.reformat`
Args: `files[]`
5. `code.optimizeImports`
Args: `files[]`

Backend API:

1. `WriteCommandAction`
2. `CommandProcessor` (undo/redo boundary)
3. Rename refactoring API
4. `CodeStyleManager` / import optimizer

Lock/safety:

1. Всегда `WriteCommandAction`
2. `edit.applyPatch` и `refactor.rename` требуют confirm
3. Hard limits v0:
1. не более 50 файлов за операцию
2. не более 5000 измененных строк
3. запрет на бинарные файлы

## 4.5 Build/Test/Run

1. `run.listConfigurations`
Args: `kind?`
2. `run.execute`
Args: `configurationName`, `mode`, `timeoutMs?`
3. `build.project`
Args: `scope`, `timeoutMs?`
4. `test.run`
Args: `target`, `framework?`, `timeoutMs?`

Backend API:

1. `RunManager`, execution subsystem, process handlers

Lock/safety:

1. Без `WriteCommandAction`
2. Может требовать confirm по политике CI/ресурсов

## 5. Policy engine v0

## 5.1 Confirm policy

Подтверждение обязательно, если:

1. Любое изменение файлов.
2. Операция затрагивает более 10 файлов.
3. Запуск внешних команд вне allowlist.

Формат:

```json
{
  "confirmationRequired": true,
  "confirmToken": "op-abc",
  "summary": {
    "files": 12,
    "changedLines": 640
  }
}
```

## 5.2 Path and scope policy

1. Разрешены только project content roots по умолчанию.
2. Отдельный флаг для изменений в generated/output директориях.
3. Отдельный denylist для `.idea/**`, `*.iml` в v0.

## 5.3 Concurrency policy

1. Один mutating tool одновременно.
2. Read tools можно параллелить.
3. Очередь операций на уровне `projectId`.

## 6. Минимальные сервисы плагина

1. `AgentToolFacade`
2. `ToolExecutionService`
3. `ToolSafetyPolicyService`
4. `PsiSemanticService`
5. `EditService`
6. `RunService`
7. `AgentAuditLogService`

## 7. Observability и аудит

Лог для каждой операции:

1. `requestId`, `tool`, `actor`, `timestamp`.
2. Затронутые файлы.
3. Дельта по строкам.
4. Статус `preview/applied/rolledBack`.
5. Ссылка на undo command id.

## 8. Release profile для первого включения

Включить:

1. `fs.readFile`
2. `fs.listFiles`
3. `text.search`
4. `symbol.search`
5. `symbol.goToDeclaration`
6. `analysis.getFileProblems`
7. `edit.previewPatch`
8. `edit.applyPatch`
9. `code.reformat`
10. `run.listConfigurations`

Отложить до v1:

1. `symbol.findUsages` на весь workspace
2. `type/call hierarchy` глубже 2 уровней
3. `refactor.rename` cross-language
4. авто-commit в VCS

## 9. Что это дает агенту в запущенной IDEA

1. Доступ к индексам/PSI без подъема отдельного LSP runtime.
2. Семантические операции уровня IDE, а не только текстовые.
3. Контролируемые правки с undo и подтверждением.
4. Единый протокол tool-вызовов для разных моделей/агентов.
