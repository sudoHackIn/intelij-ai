# IDEA Agent Plugin MVP Blueprint

## 1. Цель

Собрать минимальный, безопасный и расширяемый плагин для уже запущенной IDEA, который дает AI-агенту доступ к ключевым IDE-возможностям:

1. read/search
2. semantic navigation
3. diagnostics
4. safe edits
5. run/build integration

## 2. Структура модулей

Рекомендуемое разбиение:

1. `agent-plugin-api`
2. `agent-plugin-core`
3. `agent-plugin-transport`
4. `agent-plugin-tools`
5. `agent-plugin-impl-idea`

## 3. plugin.xml skeleton

```xml
<idea-plugin>
  <id>com.yourorg.agent.tools</id>
  <name>Agent Tools Bridge</name>
  <vendor>YourOrg</vendor>

  <depends>com.intellij.modules.platform</depends>
  <depends>com.intellij.modules.lang</depends>
  <depends>com.intellij.modules.java</depends>

  <extensions defaultExtensionNs="com.intellij">
    <applicationService serviceImplementation="com.yourorg.agent.core.AgentToolFacadeImpl"/>
    <applicationService serviceImplementation="com.yourorg.agent.core.ToolExecutionServiceImpl"/>
    <applicationService serviceImplementation="com.yourorg.agent.core.ToolSafetyPolicyServiceImpl"/>
    <applicationService serviceImplementation="com.yourorg.agent.core.AgentAuditLogServiceImpl"/>

    <projectService serviceImplementation="com.yourorg.agent.idea.IdeaContextService"/>
    <projectService serviceImplementation="com.yourorg.agent.idea.IdeaPsiSemanticService"/>
    <projectService serviceImplementation="com.yourorg.agent.idea.IdeaEditService"/>
    <projectService serviceImplementation="com.yourorg.agent.idea.IdeaRunService"/>

    <postStartupActivity implementation="com.yourorg.agent.transport.AgentTransportStartupActivity"/>
  </extensions>
</idea-plugin>
```

## 4. Главные интерфейсы (Kotlin)

```kotlin
interface AgentToolFacade {
  suspend fun execute(request: ToolRequest): ToolResponse
}

data class ToolRequest(
  val requestId: String,
  val tool: String,
  val args: Map<String, Any?>,
  val context: ToolContext
)

data class ToolContext(
  val projectId: String,
  val sessionId: String,
  val cancellationToken: String?
)

data class ToolResponse(
  val requestId: String,
  val ok: Boolean,
  val result: Any?,
  val error: ToolError?,
  val meta: ToolMeta
)

data class ToolError(val code: String, val message: String, val retryable: Boolean)
data class ToolMeta(val toolVersion: String, val durationMs: Long)
```

```kotlin
interface ToolExecutionService {
  suspend fun <T> runRead(project: Project, op: String, action: () -> T): T
  suspend fun <T> runWrite(project: Project, op: String, action: () -> T): T
}
```

```kotlin
interface ToolSafetyPolicyService {
  fun validate(request: ToolRequest): PolicyDecision
  fun requireConfirmation(request: ToolRequest): ConfirmationRequirement?
}
```

```kotlin
interface ContextService {
  fun getActiveFile(project: Project): VirtualFile?
  fun getCaretOffset(project: Project): Int?
}
```

```kotlin
interface PsiSemanticService {
  fun searchSymbol(project: Project, query: String, limit: Int): List<Any>
  fun goToDeclaration(project: Project, file: VirtualFile, offset: Int): Any?
  fun getFileProblems(project: Project, file: VirtualFile): List<Any>
}
```

```kotlin
interface EditService {
  fun previewPatch(project: Project, changes: List<FileChange>): PatchPreview
  fun applyPatch(project: Project, changes: List<FileChange>, confirmToken: String): ApplyResult
  fun reformat(project: Project, files: List<VirtualFile>): Int
}
```

```kotlin
interface RunService {
  fun listConfigurations(project: Project): List<String>
}
```

## 5. Инструменты MVP (что выставляем агенту)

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

## 6. Маппинг на IntelliJ API

1. `fs.*` -> `VirtualFile`, `VfsUtilCore`, `ProjectFileIndex`
2. `text.search` -> `PsiSearchHelper` и search infrastructure
3. `symbol.search` -> `PsiShortNamesCache`, symbol contributors
4. `symbol.goToDeclaration` -> `PsiReference.resolve()`
5. `analysis.getFileProblems` -> `DaemonCodeAnalyzer` / highlighting
6. `edit.*` -> `WriteCommandAction`, `CommandProcessor`, `PsiDocumentManager`
7. `code.reformat` -> `CodeStyleManager`
8. `run.listConfigurations` -> `RunManager`

## 7. Safety policy v0

1. `edit.applyPatch` только после `edit.previewPatch`.
2. Любая write-операция требует confirm token.
3. Лимиты apply:
1. до 50 файлов
2. до 5000 измененных строк
4. Бинарные файлы запрещены.
5. Правки только в `project content roots`.

## 8. Поток выполнения запроса

1. Transport получает JSON request.
2. `AgentToolFacade.execute(...)`.
3. `ToolSafetyPolicyService.validate(...)`.
4. Dispatch в нужный tool handler.
5. Выполнение через `runRead` или `runWrite`.
6. Аудит и возврат `ToolResponse`.

## 9. Первый коммит (практический порядок)

1. `plugin.xml` + сервисы-заглушки.
2. `AgentToolFacadeImpl` с router для 10 MVP tools.
3. Реализовать `fs.readFile`, `text.search`, `symbol.search`.
4. Реализовать `edit.previewPatch` без фактического apply.
5. Добавить базовый audit log.

## 10. Следующий шаг после MVP

1. Включить `symbol.findUsages`.
2. Добавить `refactor.rename` с preview и confirm.
3. Добавить `run.execute`/`test.run` с timeout и cancellation.
4. Добавить richer context (open tabs, current selection, recent edits).
