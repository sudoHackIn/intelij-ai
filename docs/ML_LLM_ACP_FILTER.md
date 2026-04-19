# ML-LLM ACP filter (IU-2025.1.7)

Источник: `build/idea-sandbox/IU-2025.1.7/plugins/ml-llm/lib/ml-llm.jar!/META-INF/plugin.xml`
(рабочая копия: `/tmp/ml-llm-plugin.xml`).

## Что относится к ACP-режиму напрямую (ACP core)
1. `intellij.ml.llm.agents.acp`
2. `intellij.ml.llm.agents.acp.json`
3. `intellij.ml.llm.agents.acp.embeddedMcp`

## ACP-смежные модули (зависят от `agents.acp`)
1. `intellij.ml.llm.agents.skills`
2. `intellij.ml.llm.agents.claude.code`
3. `intellij.ml.llm.agents.codex`

Примечание:
- `agents.claude.code` регистрирует `ml.llm.agents.acp.chatAgentExtension`.
- `agents.codex` имеет флаг `llm.agent.codex.enabled` с описанием "Enable ACP-based Codex agent".

## Что можно отсечь при анализе ACP
Если цель именно ACP-режим, обычно исключают:
- языковые модули (`java*`, `kotlin*`, `python*`, `javascript*`, `php*`, `ruby*`, `go*`, `cpp*`, `sql*`, `rust*`, `yaml*`, `json*`, `xml*`, `markdown*`, `html*`, `css*`)
- `nextEdits*`
- `inlinePromptDetector*`
- `embeddings*`
- `domains*`
- `context*`

Это общая AI-инфра или языковые интеграции, но не ACP-ядро.

## Быстрый практический фильтр
Для ACP first-pass смотри в таком порядке:
1. `intellij.ml.llm.agents.acp`
2. `intellij.ml.llm.agents.acp.json`
3. `intellij.ml.llm.agents.acp.embeddedMcp`
4. `intellij.ml.llm.agents.claude.code`
5. `intellij.ml.llm.agents.codex`
6. `intellij.ml.llm.agents.skills`
