# Headless JetBrains Runtime for Agentic Workflows (MCP)

## 1. Цель

Собрать headless runtime на базе IntelliJ Platform, который:

1. открывает и индексирует проект как IDE;
2. дает агенту семантические инструменты уровня IDE через MCP;
3. работает качественнее LSP-only подхода для Java/Kotlin и dependency-aware сценариев.

Ключевая идея: не писать новый semantic engine, а переиспользовать существующие платформенные API и плагины в headless-режиме.

## 2. Уже существующая база в репозитории

В `intellij-community` уже есть рабочий MCP-плагин и headless starter:

1. Headless starter:
   - `plugins/mcp-server/src/com/intellij/mcpserver/McpServerHeadlessStarter.kt`
   - Usage: `bazel run build:mcp_server -- mcpServer <project-path> [--port=<port>]`
2. MCP runtime:
   - `plugins/mcp-server/src/com/intellij/mcpserver/impl/McpServerService.kt`
   - `plugins/mcp-server/src/com/intellij/mcpserver/impl/McpSessionHandler.kt`
3. Toolsets:
   - `AnalysisToolset`, `SearchToolset`, `CodeInsightToolset`, `RefactoringToolset`, `ReadToolset`, `PatchToolset`, `ExecutionToolset`
   - Регистрация в `plugins/mcp-server/resources/META-INF/plugin.xml`

Следствие: MVP можно строить как расширение существующего `plugins/mcp-server`, а не как отдельный сервер с нуля.

## 3. Архитектурный план

## 3.1 Слои

1. **Headless bootstrap**
   - отвечает за запуск IDE-процесса без UI и загрузку проекта;
   - текущее ядро: `McpServerHeadlessStarter`.

2. **Project model + indexing core**
   - workspace model, roots, indexing readiness (smart/dumb), PSI lifecycle;
   - дает фундамент для семантических операций.

3. **Language/build intelligence**
   - Java PSI/indexing/refactoring;
   - Gradle/Maven import/sync через External System;
   - Kotlin подключается отдельным этапом.

4. **Protocol exposure**
   - MCP tools как внешний контракт;
   - фильтрация, безопасность, ограничения, observability.

## 3.2 Базовый runtime профиль (рекомендованный MVP)

### A. Platform Core

1. `intellij.platform.core`
2. `intellij.platform.core.impl`
3. `intellij.platform.projectModel`
4. `intellij.platform.projectModel.impl`
5. `intellij.platform.workspace.storage`
6. `intellij.platform.indexing`
7. `intellij.platform.indexing.impl`
8. `intellij.platform.lang`
9. `intellij.platform.lang.impl`
10. `intellij.platform.analysis`
11. `intellij.platform.analysis.impl`

### B. Java Semantic Core

1. `intellij.java.psi`
2. `intellij.java.psi.impl`
3. `intellij.java.indexing`
4. `intellij.java.indexing.impl`
5. `intellij.java.impl.refactorings`

### C. Build-System Intelligence

1. `intellij.platform.externalSystem`
2. `intellij.platform.externalSystem.impl`
3. `intellij.gradle` (+ `intellij.gradle.common`, `intellij.gradle.settings`, tooling modules)
4. `intellij.maven` (+ model/plugin/server/indexer/jps modules)

### D. MCP Exposure

1. `intellij.mcpserver`
2. `intellij.mcpserver.stdio`

## 4. Основные API и компоненты для реализации

## 4.1 Project/workspace lifecycle

1. `ProjectManager`
2. `ModuleManager`
3. `ProjectRootManager`
4. `OrderEnumerator`
5. `WorkspaceModelImpl`
6. `EntityStorage` / `MutableEntityStorage`
7. `DumbService`

## 4.2 PSI/index/search

1. `PsiManager` / `PsiManagerImpl`
2. `PsiDocumentManager`
3. `ResolveCache`
4. `FileBasedIndex` / `FileBasedIndexImpl`
5. `StubIndex` / `StubIndexImpl`
6. `PsiSearchHelper`
7. `ReferencesSearch`
8. `JavaPsiFacade`

## 4.3 Refactoring/analysis

1. `RenameProcessor`
2. `SafeDeleteProcessor`
3. `MoveClassesOrPackagesProcessor`
4. `RefactoringFactory`
5. `DaemonCodeAnalyzer`
6. `LocalInspectionTool`
7. `GlobalInspectionContext`

## 4.4 Gradle/Maven import

1. `ExternalSystemProjectResolver`
2. `ImportSpecBuilder`
3. `GradleProjectResolver`
4. `GradleModelFetchActionRunner`
5. `GradleSyncProjectConfigurator`
6. `MavenProjectsManager`
7. `MavenProjectResolver`

## 5. MCP контракт (первый релиз)

Минимальный high-value набор:

1. `open_project` / `project_status` (including indexing state)
2. `find_symbol` (scope: project|dependencies|all)
3. `find_usages` (scope: project|dependencies|all)
4. `find_declaration`
5. `find_implementations`
6. `type_hierarchy`
7. `rename_symbol` (preview/apply)
8. `move_class_or_package` (preview/apply)
9. `safe_delete` (with usage checks)
10. `lint_files` / `get_file_problems` (changed scope by default)

Для долгих операций:

1. timeout + cooperative cancellation;
2. progress events;
3. structured diagnostics;
4. side-effect tracking (измененные файлы/VFS события).

## 6. Фазы внедрения

## Phase 0: Stabilize existing MCP headless path

1. Зафиксировать baseline на `plugins/mcp-server`.
2. Проверить сценарии старта/остановки/портов/изоляции сессий.
3. Убрать или скрыть low-value tools для первого релиза.

## Phase 1: Platform + Java MVP

1. Поднять profile A + B.
2. Гарантировать deterministic project open + smart mode wait.
3. Довести качество `find_symbol/find_usages/rename`.

## Phase 2: Dependency-aware intelligence

1. Подключить profile C.
2. Усилить поиск и навигацию по dependency graph.
3. Поддержать partial/full sync и корректный reindex lifecycle.

## Phase 3: Kotlin rollout

1. Подключать Kotlin не целиком, а вертикальными slices:
   - search;
   - highlighting/analysis;
   - refactorings.
2. Отдельно измерять стоимость по времени старта/индексации/памяти.

## 7. Нефункциональные требования

1. **Determinism**: одинаковые результаты для одинакового состояния проекта.
2. **Cancellation safety**: корректная остановка на любой фазе.
3. **Isolation**: сессии не протекают друг в друга (state/permissions/tools).
4. **Observability**: latency, fail-rate, dumb->smart, import duration, index freshness.
5. **Security**: явные boundaries для file/shell/execution tools.

## 8. Риски и меры

1. **Широкий dependency graph платформы**
   - Мера: staged profile (A->B->C), не включать все плагины сразу.
2. **Нестабильность import/sync в больших monorepo**
   - Мера: fallback paths, retry policy, explicit sync states.
3. **Высокая стоимость Kotlin-плагина**
   - Мера: отложенный rollout и избирательное подключение модулей.
4. **Tool noise для LLM**
   - Мера: tool filtering по policy/клиенту/сценарию.

## 9. Практический план запуска работ

1. Зафиксировать `Headless Runtime Profile v0` = A + B + MCP.
2. Добавить e2e сценарии:
   - open project;
   - wait smart mode;
   - symbol search;
   - usages;
   - rename with preview/apply.
3. Подключить C (Gradle/Maven) и сравнить:
   - recall по usages в dependencies;
   - correctness refactorings;
   - latency и memory footprint.
4. После стабилизации добавить Kotlin slices.

## 10. Ожидаемый итог

Получается универсальный headless runtime, который:

1. для агентов отдает IDE-grade семантику через MCP;
2. для людей может быть использован как backend (MCP/LSP bridge поверх того же ядра);
3. превосходит LSP-only стек в сценариях dependency-aware поиска и безопасного рефакторинга.

## 11. Concrete Manifest

Детальный `v0` manifest (точные `.iml`, Bazel targets, MCP on/off policy):

1. `docs/headless-jetbrains-runtime-manifest-v0.md`

## 12. Tool Contract v0

Детальный `v0` tool-layer контракт (схемы вызовов, lock/policy, safety):

1. `docs/headless-jetbrains-runtime-tool-contract-v0.md`
