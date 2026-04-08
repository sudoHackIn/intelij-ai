# Kilo Plugin: Current Architecture and Runtime Logic

## Scope
This document summarizes how the analyzed `Kilo Code` plugin currently works in IntelliJ-based IDEs, based on local artifact inspection:
- ZIP bundle: `/Users/vladislav/projects/idea-ai/Kilo_Code-5.10.4.zip`
- Unpacked plugin: `/Users/vladislav/projects/idea-ai/Kilo Code`
- Main plugin JAR: `/Users/vladislav/projects/idea-ai/Kilo Code/lib/Kilo Code-5.10.4.jar`

This is a reverse-engineering style technical note for our ACP/MCP plugin planning.

## High-level Architecture
Kilo is built as a layered system:
1. JetBrains host plugin (Kotlin/JVM):
- Registers ToolWindow and IDE integrations.
- Manages webview container and native IDE services.
- Bridges runtime calls to IntelliJ APIs.

2. Web UI (JCEF webview):
- Chat/task UI is rendered as a JS web app.
- Runs inside ToolWindow via a webview container.

3. Extension runtime (Node/JS):
- Agent/runtime logic lives in JS bundle (`dist/extension.js`).
- Manages task state, tools, modes, approvals, MCP orchestration.

4. IPC/RPC bridge:
- Bi-directional messaging between JetBrains side and JS runtime.
- MainThread adapters expose IDE capabilities to runtime.

## Plugin Entry and UI Boot
From `META-INF/plugin.xml` in `Kilo Code-5.10.4.jar`:
- ToolWindow factory: `ai.kilocode.jetbrains.ui.RooToolWindowFactory`
- Post-startup activity: plugin startup hook initializes runtime subsystem.
- Terminal customizer and action registrations are also present.

Observed runtime/UI classes in JAR:
- `ai.kilocode.jetbrains.ui.RooToolWindowFactory`
- `ai.kilocode.jetbrains.webview.WebViewInstance`
- `ai.kilocode.jetbrains.webview.WebViewManager`

Conclusion:
- UI is not a classic Swing-heavy chat panel.
- Main UX is rendered in webview (JCEF) and embedded into IntelliJ ToolWindow.

## Runtime and Process Model
Main logic artifacts:
- Web/extension runtime: `kilocode/dist/extension.js`
- Agent process runtime: `kilocode/dist/agent-runtime-process.js`

Observed behavior from runtime strings/symbols:
- Explicit message APIs such as `sendWebviewMessage`, `showTaskWithId`, `askResponse`, `singleCompletion`.
- Runtime state propagation via `state` / `stateChange` events.
- Configuration injection path exists (`injectConfiguration`, `injectSecrets`).

Interpretation:
- Webview UI sends intent/messages.
- Runtime executes orchestration and state transitions.
- JetBrains side provides IDE-native actions and environment bridging.

## JetBrains Bridge Layer (IDE Integration)
Main classes/packages:
- `ai.kilocode.jetbrains.core.ExtensionHostManager`
- `ai.kilocode.jetbrains.core.RPCManager`
- `ai.kilocode.jetbrains.core.PluginContext`
- `ai.kilocode.jetbrains.actors.MainThread*`

Notable actor surfaces:
- `MainThreadCommands`
- `MainThreadWebviews`
- `MainThreadTerminalService`
- `MainThreadFileSystem`
- `MainThreadTextEditors`
- `MainThreadSearch`
- `MainThreadLanguageFeatures`

Meaning:
- Runtime can request native IDE operations through RPC proxies.
- IntelliJ-specific capabilities are exposed via these actor endpoints.

## UI Features Exposed (from package metadata)
`kilocode/package.json` and `package.nls.json` show:
- Commands and UX actions:
  - New Task, Modes, Task History, Profile, Settings, Marketplace
  - Explain/Fix/Improve Code
  - Add To Context
  - Terminal add/fix/explain/generate command
  - Agent Manager open
- Configuration includes:
  - `kilo-code.toolProtocol` with enum: `xml` (default), `native`
  - `settings.useAgentRules` (AGENTS.md support)

## MCP Integration (Current State)
MCP is first-class in this architecture.

Evidence:
- Dependency in `kilocode/package.json`:
  - `@modelcontextprotocol/sdk`
- Localization/messages for MCP operations exist (`mcp.json` locales and `McpBundle.properties`).
- Runtime includes MCP hub logic and marketplace flows.

### MCP config files
Two config scopes are used:
1. Global settings file:
- `mcp_settings.json`
- Located under plugin settings storage directory (`.../settings/mcp_settings.json`)

2. Project settings file:
- `.kilocode/mcp.json`
- Watched by file system watcher in workspace.

### MCP server schema (from runtime validation snippets)
Root:
- `mcpServers: Record<string, ServerConfig>`

Supported server types:
1. `stdio`
- Required: `command`
- Optional: `args`, `cwd`, `env`

2. `sse`
- Required: `url`
- Optional: `headers`, `oauth`

3. `streamable-http`
- Required: `url`
- Optional: `headers`, `oauth`

Common options include:
- `disabled`, `timeout`, `alwaysAllow`, `watchPaths`, `disabledTools`

Runtime enforces shape and mutual exclusivity rules between stdio and URL-based transports.

### MCP lifecycle logic
Observed responsibilities:
- Initialize global and project MCP servers.
- Watch config files and debounce reconnect/update operations.
- Connect/disconnect/reconnect per server and propagate status changes to webview.
- Handle OAuth token flow for MCP servers where configured.
- Surface marketplace catalog and download/install flow for MCP templates.

## Agent Manager (CLI-related)
`KilocodeBundle.properties` includes strings such as:
- `Run kilocode auth`
- `Run kilocode config`
- Install/update local/global CLI
- Session start errors for agent manager

Interpretation:
- There is explicit UX around managing an external CLI path/session in addition to in-plugin runtime.

## Storage and Project Artifacts
Inferred storage model:
- Task artifacts include files like:
  - `ui_messages.json`
  - `api_conversation_history.json`
- Plugin settings directory includes:
  - `mcp_settings.json`
  - `custom_modes.yaml`
- Workspace-level custom files include:
  - `.kilocode/mcp.json`
  - `.kilocode/rules`
  - `.kilocode/workflows`

## Practical Implications for Our Plugin
For our own ACP/MCP integration plugin, this architecture suggests:
1. Keep UI as webview app for speed and flexibility.
2. Keep JetBrains side thin but strong on context bridge (PSI/editor/files/terminal/search).
3. Isolate backend adapter so we can switch:
- MCP tools mode
- ACP main-agent mode
- External CLI mode (e.g., qwen)
4. Use project-level config file patterns similar to `.kilocode/*` for predictability.

## Known Limits of This Analysis
- This document is based on binary/runtime inspection of packaged artifacts, not full source-level step debugging of every call path.
- Some details (especially exact method-level control flow) are inferred from symbols, manifests, and bundled runtime strings.
