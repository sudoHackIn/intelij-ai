# DevoxxGenie Research + ACP-only Plan

## Snapshot
- Source analyzed: `devoxx/DevoxxGenieIDEAPlugin`
- Revision used for analysis: `5d6336a` (2026-04-02)
- Goal: build our own plugin in pure Kotlin with ACP runner as primary execution path

## What We Found in DevoxxGenie

### 1. Execution architecture
- Prompt execution is strategy-based.
- Strategies include built-in LLM, CLI runners, ACP runners, and web-search path.
- ACP and CLI paths bypass LangChain chat models and use dedicated runners.

### 2. ACP implementation (valuable for us)
- JSON-RPC 2.0 transport over stdin/stdout.
- Lifecycle: `start -> initialize -> session/new -> session/prompt`.
- Streaming via notifications (`session/update`) with text chunks and tool call updates.
- Request/response correlation, timeout handling, process lifecycle and cancellation.

### 3. SDD implementation (valuable UX)
- Task management around Backlog.md-compatible markdown specs.
- Features: Task List, Kanban, dependency sorting (topological), Agent Loop.
- Runner can execute tasks sequentially and in dependency layers (parallel mode).

### 4. UI implementation
- Main chat UI is Compose Desktop based.
- Tool window supports multiple chat tabs and persistent conversation history.

## Product Decision We Agreed

### Primary constraint
- No model token/direct cloud access.
- Main access path is ACP runners.

### Therefore
- Build ACP-first plugin where chat execution goes only through ACP.
- Postpone all features that require direct cloud/local model adapters.

## Scope Decisions

### Keep for MVP
- ACP runner configuration and test connection.
- Chat tool window.
- Prompt streaming from ACP.
- Cancel/stop current ACP run.
- Conversation history and tabs.
- IDE context attachment (selected text/files) in prompts.
- SDD UX foundation (Task List/Kanban/Agent Loop), executed via ACP.

### Postpone
- Direct model providers (OpenAI/Anthropic/etc.).
- In-plugin custom agent mode with built-in tools/sub-agents.
- MCP marketplace and full MCP orchestration.
- RAG, security scanning, event automations, inline completion.

## OpenSpec Direction
- Preserve SDD UX, but decouple storage format.
- Introduce `SpecRepository` abstraction:
  - `OpenSpecRepository` (target)
  - `BacklogMdRepository` (optional migration/compatibility)
- Task runner and UI must depend only on `SpecRepository`.

## Implementation Backlog (ordered)
1. ACP-only plugin skeleton (done)
2. ACP settings model + persistence
3. ACP settings UI (profile, command, args, timeout, enabled)
4. ACP transport (JSON-RPC stdio)
5. ACP session client lifecycle (initialize/session/prompt)
6. Chat -> ACP stream pipeline
7. Cancel + timeout + process cleanup
8. Conversation history persistence
9. Multi-tab conversations
10. IDE context collector integration
11. External prompt API service
12. SDD domain abstraction (`SpecRepository`)
13. SDD Task List UI
14. SDD Kanban UI
15. Agent Loop via ACP (dependency ordering)
16. OpenSpec repository implementation

## Current Status in This Project
- Project reset: previous classes removed by request.
- New clean Kotlin baseline created:
  - ACP settings (state + configurable)
  - ACP chat tool window
  - Project chat session service
  - ACP executor interface with temporary stub implementation
- IntelliJ target switched to Community `2025.1.7`, build range `251.*`.

## Immediate Next Step
- Replace stub `NoopAcpExecutor` with real JSON-RPC stdio transport and streaming parser.
