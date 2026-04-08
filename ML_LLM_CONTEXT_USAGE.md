# ML-LLM: context/domains/embeddings usage (IU-2025.1.7)

Источник: `build/idea-sandbox/IU-2025.1.7/plugins/ml-llm/lib/ml-llm.jar!/META-INF/plugin.xml`
(рабочая копия для анализа: `/tmp/ml-llm-plugin.xml`).

## Короткий вывод
- `context* + domains* + embeddings*` явно используются в AI Chat.
- Эти же подсистемы участвуют в `codeGeneration` (Edit mode / многофайловые изменения / AI-генерация).
- Для `nextEdits` (inline Next Edit Suggestions) прямой зависимости на `context*`, `domains*`, `embeddings*` не видно: у `nextEdits` отдельный пайплайн контекста.

## Что подтверждает использование в Chat
- Модуль `intellij.ml.llm.chat` зависит от:
  - `intellij.ml.llm.context`
  - `intellij.ml.llm.context.ide`
  - `intellij.ml.llm.context.llm`
- В `chat` зарегистрированы extension points и providers для контекста (`chatContextProvider`, `chatContextFilter`, `codeContextProvider` и т.п.).

## Что подтверждает использование в CodeGeneration
- Модуль `intellij.ml.llm.codeGeneration` зависит от:
  - `intellij.ml.llm.context`
  - `intellij.ml.llm.context.ide`
  - `intellij.ml.llm.context.llm`
  - а также от `intellij.ml.llm.chat`
- В `codeGeneration` регистрируются:
  - `contextRetrieverFactory` (несколько)
  - `retrievalSessionRegistrar`
  - `chatContextFilter`

## Роль domains
- `intellij.ml.llm.domains` задает EP для domain-провайдеров/ассоциаций/команд.
- `intellij.ml.llm.domains.ide` зависит от `domains`, `context*`, `chat`, `codeGeneration`.
- `domains.ide` регистрирует:
  - `chatContextProvider`
  - `codeContextAttachmentsProvider`
  - `retrievalSessionRegistrar` для Chat и CodeGeneration

## Роль embeddings
- `intellij.ml.llm.embeddings` (separate-jar) зависит от `chat` и `context`.
- Регистрирует `contextRetrieverFactory`:
  - `com.intellij.ml.llm.embeddings.retrievers.TextChunksRetrieverFactory`
- Содержит индексацию/поиск эмбеддингов (startup activity, fileBasedIndex, native/local storage настройки).

## Почему это не основной путь для NextEdits
- `intellij.ml.llm.nextEdits.backend` не содержит прямых зависимостей на `context*`, `domains*`, `embeddings*`.
- У `nextEdits` свой контекстный набор классов (`...nextEdits.backend.provider.context...`) и история правок (`...nextEdits.backend.history...`).

## Практическая интерпретация
- Chat и Edit mode: используют общий контекстный контур (context/domains/embeddings).
- Inline Next Edit Suggestions: в основном отдельный runtime-пайплайн (локальный контекст + история), без явной жесткой связки с embeddings.
