# Headless JetBrains Runtime Manifest v0

Этот документ фиксирует конкретный минимальный состав для первого релиза headless runtime:

1. список `.iml` модулей;
2. список Bazel target'ов (в рекомендуемом порядке проверки/сборки);
3. MCP policy: что включить и что выключить на старте.

---

## 1. Scope v0

`v0` ориентирован на Java-first агентный runtime:

1. IDE-grade navigation/search/refactoring;
2. dependency-aware model через External System + Gradle/Maven;
3. MCP интерфейс с ограниченным и безопасным набором tools.

Kotlin в `v0` не включается целиком; подключается фазами после стабилизации.

---

## 2. Concrete `.iml` Manifest

## 2.1 Platform Core

1. `platform/core-api/intellij.platform.core.iml`
2. `platform/core-impl/intellij.platform.core.impl.iml`
3. `platform/projectModel-api/intellij.platform.projectModel.iml`
4. `platform/projectModel-impl/intellij.platform.projectModel.impl.iml`
5. `platform/workspace/storage/intellij.platform.workspace.storage.iml`
6. `platform/indexing-api/intellij.platform.indexing.iml`
7. `platform/indexing-impl/intellij.platform.indexing.impl.iml`
8. `platform/lang-api/intellij.platform.lang.iml`
9. `platform/lang-impl/intellij.platform.lang.impl.iml`
10. `platform/analysis-api/intellij.platform.analysis.iml`
11. `platform/analysis-impl/intellij.platform.analysis.impl.iml`

## 2.2 Java Semantic Layer

1. `java/java-psi-api/intellij.java.psi.iml`
2. `java/java-psi-impl/intellij.java.psi.impl.iml`
3. `java/java-indexing-api/intellij.java.indexing.iml`
4. `java/java-indexing-impl/intellij.java.indexing.impl.iml`
5. `java/java-impl-refactorings/intellij.java.impl.refactorings.iml`

## 2.3 Build-System Layer

1. `platform/external-system-api/intellij.platform.externalSystem.iml`
2. `platform/external-system-impl/intellij.platform.externalSystem.impl.iml`
3. `plugins/gradle/intellij.gradle.iml`
4. `plugins/gradle/plugin/intellij.gradle.plugin.iml`
5. `plugins/maven/intellij.maven.iml`
6. `plugins/maven/plugin/intellij.maven.plugin.iml`

## 2.4 MCP Exposure Layer

1. `plugins/mcp-server/intellij.mcpserver.iml`
2. `plugins/mcp-server/mcpserver.stdio/intellij.mcpserver.stdio.iml`

---

## 3. Bazel Targets (Recommended Build/Validation Order)

Bazel сам строит граф зависимостей, но для управляемого rollout удобно проверять слой за слоем.

## 3.1 Layer A: Platform Core

1. `//platform/core-api:core`
2. `//platform/core-impl:core-impl`
3. `//platform/projectModel-api:projectModel`
4. `//platform/projectModel-impl:projectModel-impl`
5. `//platform/workspace/storage:storage`
6. `//platform/indexing-api:indexing`
7. `//platform/indexing-impl:indexing-impl`
8. `//platform/lang-api:lang`
9. `//platform/lang-impl:lang-impl`
10. `//platform/analysis-api:analysis`
11. `//platform/analysis-impl:analysis-impl`

## 3.2 Layer B: Java Semantic

1. `//java/java-psi-api:psi`
2. `//java/java-psi-impl:psi-impl`
3. `//java/java-indexing-api:indexing`
4. `//java/java-indexing-impl:indexing-impl`
5. `//java/java-impl-refactorings:impl-refactorings`

## 3.3 Layer C: External Build Systems

1. `//platform/external-system-api:externalSystem`
2. `//platform/external-system-impl:externalSystem-impl`
3. `//plugins/gradle:gradle`
4. `//plugins/maven:maven`

## 3.4 Layer D: MCP

1. `//plugins/mcp-server/mcpserver.stdio:mcpserver.stdio`
2. `//plugins/mcp-server:mcpserver`

## 3.5 Headless Run Entry

Headless starter usage (из кода):

1. `bazel run build:mcp_server -- mcpServer <project-path> [--port=<port>]`

Источник: `plugins/mcp-server/src/com/intellij/mcpserver/McpServerHeadlessStarter.kt`.

---

## 4. MCP Toolset Policy for Release v0

## 4.1 Keep Enabled (by default)

1. `ReadToolset`
2. `SearchToolset`
3. `CodeInsightToolset`
4. `RefactoringToolset`
5. `AnalysisToolset`
6. `PatchToolset`
7. `FormattingToolset` (опционально; можно выключить, если нужен максимально консервативный режим)

## 4.2 Disable in v0

1. `UniversalToolset` (`execute_tool`) — слишком широкие полномочия.
2. `ExecutionToolset` (`get_run_configurations`, `execute_run_configuration`) — отложить до отдельной модели sandbox/quotas.
3. `TextToolset` (`replace_text_in_file`) — дублирует patch-путь с меньшей управляемостью.
4. `TerminalToolset` (`execute_terminal_command`) — выключить по умолчанию.
5. `VcsToolset` (`get_repositories`, `git_status`) — можно включать позже как read-only расширение.
6. `FileToolset` частично:
   - оставить только безопасные read-only tools;
   - выключить `create_new_file`, `open_file_in_editor`.

## 4.3 Tool-level Allowlist for v0

Рекомендуемый allowlist (конкретные MCP tool names):

1. `read_file`
2. `search_text`
3. `search_regex`
4. `search_symbol`
5. `search_file`
6. `get_symbol_info`
7. `rename_refactoring`
8. `lint_files`
9. `get_file_problems`
10. `get_project_modules`
11. `get_project_dependencies`
12. `apply_patch`
13. `reformat_file`
14. `list_directory_tree` (опционально)
15. `get_all_open_file_paths` (опционально)

Явно не включать в `v0`:

1. `execute_tool`
2. `execute_run_configuration`
3. `get_run_configurations`
4. `execute_terminal_command`
5. `replace_text_in_file`
6. `create_new_file`
7. `open_file_in_editor`
8. `build_project`
9. `git_status`
10. `get_repositories`

---

## 5. Suggested Release Profiles

## 5.1 `headless-java-mcp-min`

Включает:

1. Layer A + B + D;
2. MCP allowlist из раздела 4.3;
3. без Gradle/Maven import.

Использование:

1. для быстрых semantic задач в уже корректно открывающихся проектах;
2. для smoke/perf baseline.

## 5.2 `headless-java-mcp-deps`

Включает:

1. Layer A + B + C + D;
2. MCP allowlist из раздела 4.3.

Использование:

1. dependency-aware поиск/рефакторинг;
2. monorepo и сложные Gradle/Maven сценарии.

---

## 6. Rollout Checklist

1. Собрать Layer A->D по порядку.
2. Прогнать e2e:
   - open project;
   - wait smart mode;
   - search symbol;
   - find usages;
   - rename with preview/apply.
3. Проверить policy:
   - что запрещенные tools реально не видны/не вызываются;
   - что allowlist покрывает типовые agent сценарии.
4. Зафиксировать baseline метрики:
   - startup latency;
   - time-to-smart;
   - search/refactor p50/p95;
   - memory footprint.

