# AstraCode — Complete Project Specification

## 1. Project Overview

AstraCode is a mobile-native Android development environment intended to let developers create, edit, run, build, test, debug, version, and deploy software directly from an ARM64 Android device. It combines the core capabilities normally spread across a code editor, terminal, Git client, build environment, remote development client, and AI-assisted development workspace.

The product is designed around a practical constraint: a phone has less memory, storage, sustained CPU capacity, and screen space than a desktop workstation. AstraCode therefore separates heavy work from the user interface, bounds memory and output, makes long-running work visible, and protects source files during every automated operation.

**Product goal:** make a capable, recoverable, and extensible development workstation available on Android, with local execution where the device can support it and optional remote execution where it cannot.

**Target platform:** Android devices using ARM64, with a mobile-first interface and resource-aware execution.

**Core principles**
- Mobile-native: touch, soft keyboards, Android lifecycle, notifications, and small screens are first-class design constraints.
- Modular: editor, terminal, filesystem, build engine, and integrations have clear boundaries.
- Safe by default: protect files, credentials, and user data; require approval for consequential operations.
- Recoverable: interrupted tasks and application restarts must not silently destroy work.
- Observable: show task progress, errors, logs, resource use, and operation outcomes.
- Extensible: support additional languages, runtimes, providers, and extensions without rewriting the core.
- Honest capability reporting: distinguish features that are implemented and verified from planned capabilities.

> This document describes the intended product and implementation design. A feature listed here is not automatically proof that it is already implemented. Actual implementation status must be checked against the source code and build results.

## 2. Architecture and Repository Structure

AstraCode is organized as a multi-module Android monorepo. The application shell coordinates the modules; core modules provide reusable infrastructure; feature modules provide user-facing development capabilities.

```text
AstraCode/
├── settings.gradle.kts
├── build.gradle.kts
├── app/                      # Main application shell and navigation
├── feature-editor/           # Code editor and language intelligence
├── feature-terminal/         # Managed shell and process controls
├── core-filesystem/           # Safe file operations, indexing, and caching
├── core-buildengine/          # Toolchains, build orchestration, and packaging
└── core-connectors/           # AI, GitHub, remote services, and integrations
```

The exact package layout and additional modules may evolve as implementation is verified. The module names above describe the intended responsibility boundaries.

### 2.1 app — Application Shell

**What it owns**
- Application entry point, navigation, top-level screens, global state, and dependency wiring.
- Project/workspace selection and the shared development layout.
- Global task indicators, notifications entry points, settings, and permission prompts.
- Coordination between editor, terminal, build output, Git status, preview, and AI panels.

**How it should work**
- Keep UI state in lifecycle-aware state holders.
- Observe feature state through stable interfaces and reactive streams.
- Delegate disk, network, parsing, and process work to the appropriate modules.
- Avoid placing build, filesystem, or provider logic directly inside UI screens.

**Why this separation matters**
The app shell should coordinate features, not become a giant class containing every feature. This keeps navigation and UI changes from breaking lower-level systems.

### 2.2 feature-editor — Code Editor

Owns text editing, rendering, cursor/selection behavior, editor actions, syntax presentation, and the client side of language intelligence.

### 2.3 feature-terminal — Terminal and Process Control

Owns terminal presentation, command entry, interactive input/output, process lifecycle controls, and the connection to managed execution environments.

### 2.4 core-filesystem — File and Workspace Infrastructure

Owns safe file access, atomic writes, directory traversal, indexing, file watchers, cache management, and workspace boundaries. Other modules use its interfaces instead of implementing their own unsafe file writes.

### 2.5 core-buildengine — Build and Packaging Infrastructure

Owns build profiles, toolchain/runtime coordination, build execution, diagnostics parsing, artifact discovery, validation, and packaging workflows.

### 2.6 core-connectors — External Integrations

Owns provider adapters, authentication integration, GitHub and other remote service clients, network request policy, and integration-specific data mapping. Secrets must be supplied through secure credential interfaces rather than copied into ordinary settings or logs.

### 2.7 Shared technical infrastructure

- Kotlin Coroutines: use `Dispatchers.Main` for UI work, `Dispatchers.IO` for disk/network operations, and `Dispatchers.Default` for CPU-bound parsing and transformations.
- StateFlow and SharedFlow: expose observable state and decoupled events between modules.
- Lifecycle-aware components: stop, resume, or clean up work according to Android lifecycle rules.
- Dependency injection or explicit constructor wiring: make dependencies testable and avoid hidden global state.
- A shared event model: connect build diagnostics, terminal output, editor navigation, Git changes, and AI task status without circular dependencies.

## 3. Project and Workspace Management

**Purpose:** manage the full lifecycle of a user's projects and restore a useful working state after interruptions.

**Capabilities**
- Create, open, rename, duplicate, archive, restore, import, export, and delete projects.
- Store project metadata such as language, framework, runtime requirements, dependencies, build commands, test commands, and project-specific settings.
- Maintain the active project, open files, selected file, editor state, and recoverable terminal sessions.
- Detect external changes made by Git, terminal commands, AI operations, or other applications.
- Index filenames, file contents, symbols, and directory structure for search.
- Apply configurable limits to file sizes, caches, indexing, temporary data, and concurrent tasks.

**How it should be implemented**
1. Give each project a stable internal identifier and a validated workspace root.
2. Store project metadata separately from source files.
3. Persist workspace/session state incrementally rather than waiting for application shutdown.
4. Watch relevant filesystem changes and reconcile them with open editor buffers.
5. Build indexes asynchronously and make them rebuildable from source files.
6. Recover from invalid metadata using safe defaults without overwriting user source files.

**Why**
A mobile app can be stopped by Android at any time. Session persistence and external-change detection prevent lost work and stale editor contents.

**Expected result**
A project can be closed or interrupted and reopened with its project configuration, open files, and recoverable workspace state intact.

## 4. File System and File Operations

**Purpose:** provide safe, consistent, thread-safe access to project files.

**Capabilities**
- Read, write, create, rename, copy, move, and delete files and directories.
- Perform atomic modifications using a temporary file followed by replacement.
- Maintain a file-tree index and an LRU (least recently used) cache for file buffers.
- Track storage consumption and warn when quotas are near.
- Restrict operations to approved workspace roots and reject path traversal.
- Notify dependent features when files change.

**How it should be implemented**
- Centralize file mutations in the filesystem module.
- Validate and normalize paths before access; do not trust paths returned by an AI model, plugin, or terminal command.
- For important writes, write to a temporary sibling file, flush it, and replace the destination only after the new content is complete.
- Use locks or version checks where multiple writers could modify the same file.
- Keep indexes and caches disposable: source files remain the authoritative data.
- Surface permission errors, missing files, and low-storage conditions as actionable results.

**Why**
An interrupted write or two features writing the same file can corrupt a project. One shared filesystem layer gives every feature the same safety rules.

**Expected result**
File operations preserve data integrity, respect workspace boundaries, and consistently notify the editor, indexer, Git view, and preview system.

## 5. Code Editor and Language Intelligence

**Purpose:** provide a responsive coding experience designed for touch screens and large source files.

**Capabilities**
- High-performance text editing using a Piece Table or Rope-style buffer.
- Syntax highlighting and language-aware token presentation.
- Diagnostics, autocomplete, hover information, symbol navigation, formatting, and refactoring through language tooling and Language Server Protocol (LSP) support.
- Undo/redo, selection, cursor navigation, find/replace, and unsaved-change tracking.
- Draft recovery and conflict detection when a file changes outside the editor.
- A coding accessory row above the soft keyboard with frequently used characters and actions such as braces, parentheses, semicolon, Tab, equals, slash, pipe, and backslash.
- Navigation from build or terminal diagnostics to the corresponding file and line.

**How it should be implemented**
- Keep the editable document in a purpose-built buffer rather than repeatedly rebuilding a large string after every keystroke.
- Separate document operations from rendering so edits remain fast as files grow.
- Render only visible lines and nearby required content where practical.
- Run lexing, parsing, and language-server communication off the UI thread.
- Apply incremental document changes to language services.
- Associate diagnostics with document versions so stale responses do not overwrite newer state.
- Persist drafts and editor state using the filesystem/session infrastructure.
- Treat LSP as a protocol boundary; language servers can be local, managed-runtime processes, or remote services where supported.

**Why**
Standard heavy text controls can become slow on large files. A purpose-built buffer and incremental language services reduce unnecessary work and keep typing responsive.

**Expected result**
Smooth editing, reliable undo/redo, useful language intelligence, and fast navigation from errors to source code. A target of 60–120 FPS is a performance goal, not a guarantee on every Android device.

## 6. Runtime and Managed Linux Terminal

**Purpose:** let users execute commands and manage development processes from the phone.

**Capabilities**
- Runtime registry containing installed runtimes, versions, architecture compatibility, installation state, and storage requirements.
- Execution profiles containing command, working directory, environment variables, and permission boundaries.
- Interactive shell input and streamed standard output/error output.
- Start, monitor, interrupt, terminate, and clean up processes.
- Bounded output history using fixed-size ring buffers.
- Distinguish normal exit codes, timeouts, cancellations, and process failures.
- Enforce execution time, output, storage, and concurrency limits.
- Support Android-hosted commands and a managed Linux userland where available.

**How it should be implemented**
- Put process creation and lifecycle management behind a terminal/execution service.
- Use a runtime registry instead of hardcoding assumptions about installed tools.
- Stream output incrementally; never accumulate unlimited terminal output in memory.
- Keep process identifiers and task state so the UI can reconnect to running work.
- Use foreground services and ongoing notifications for eligible long-running operations, following Android background-execution restrictions.
- Apply explicit working-directory and environment policies.
- Clean up child processes when a task is cancelled or exceeds its configured limits.

**Why**
Builds and development servers can run for minutes or hours. The terminal must remain responsive and bounded even when commands produce large output or run in the background.

**Expected result**
Users can run commands, interact with processes, inspect output, and understand whether a task completed, failed, timed out, or was cancelled.

## 7. Remote SSH Development

**Purpose:** allow the phone to use a remote machine for files and compute-heavy development tasks.

**Capabilities**
- Save SSH connection profiles for hosts, ports, usernames, and authentication methods.
- Authenticate using supported passwords or keys.
- Browse remote directories and execute remote shell commands.
- Transfer and synchronize files between a local project and a remote host.
- Support secure tunnels and port forwarding where implemented.
- Keep connections alive and recover from transient network interruptions.

**How it should be implemented**
- Use a maintained SSH implementation and Android secure storage for credentials and private keys.
- Verify host identity and make host-key changes visible to the user.
- Separate connection state from terminal UI state.
- Provide explicit sync direction and conflict handling; do not silently overwrite newer files.
- Use bounded retries with backoff and clear authentication/network error messages.
- Keep remote paths and commands separate from local workspace operations.

**Why**
Some Android devices cannot practically run every compiler or large build. SSH provides an optional path to remote resources without pretending the phone has desktop-class capacity.

**Expected result**
Users can connect to authorized hosts, run commands, transfer files, and inspect remote output from AstraCode.

## 8. Git Version Control

**Purpose:** provide local source-control workflows inside the development workspace.

**Capabilities**
- Initialize repositories, clone repositories, configure remotes, and manage authentication.
- Inspect working-tree status and file changes.
- Stage and unstage selected files.
- Review diffs, commit changes, and inspect commit history.
- Create and switch branches; fetch, pull, and push.
- Detect merge/rebase conflicts and provide a resolution workflow.
- Warn before destructive operations and protect uncommitted work.

**How it should be implemented**
- Integrate a Git implementation compatible with Android and supported repository formats.
- Present status and diffs in a readable mobile interface.
- Check for uncommitted changes before branch switches, resets, pulls, or other operations that may overwrite files.
- Keep credentials in secure storage and avoid printing tokens in terminal logs.
- Reconcile filesystem watchers and editor buffers after Git changes.
- Make conflict resolution explicit and verify the resulting repository state.

**Why**
Version control is essential for safe development. Users need to inspect exactly what changed and retain control over commits and remote updates.

**Expected result**
Common Git workflows can be completed without leaving the project workspace, with clear warnings and recovery paths.

## 9. GitHub Integration

**Purpose:** connect local development to hosted GitHub repositories and collaboration workflows.

**Capabilities**
- Authenticate and list repositories the user is authorized to access.
- Inspect repository metadata, branches, and supported file contents.
- Create and inspect pull requests; review changes and comments; track merge state.
- Read, create, and update issues and associate them with development work.
- Discover GitHub Actions workflows, dispatch supported workflows, monitor runs, inspect jobs/logs, and retrieve supported artifacts.
- Create releases and associate build artifacts and release information.
- Handle API rate limits, expired credentials, and network failures.

**How it should be implemented**
- Use GitHub REST and/or GraphQL API clients behind connector interfaces.
- Request only the scopes needed for enabled functionality.
- Store tokens securely and make disconnect/revocation available.
- Paginate large result sets and respect API rate-limit headers.
- Distinguish local Git operations from GitHub-hosted operations.
- Confirm consequential remote actions such as publishing a release or triggering a workflow when appropriate.

**Why**
Repository hosting, code review, issue tracking, and CI workflows are part of real software development. Integrating them reduces the need to switch between apps.

**Expected result**
Users can manage supported repository and collaboration workflows from AstraCode while retaining clear visibility into remote changes.

## 10. AI Provider and Model Configuration

**Purpose:** let users connect external AI services and configure models without binding the application to one provider.

**Capabilities**
- Add, edit, validate, disable, and remove provider connections.
- Store API credentials securely.
- Configure provider endpoints and model identifiers where supported.
- Retrieve model catalogs dynamically when the provider offers them.
- Track model limits and capabilities such as context size, modalities, streaming, and tool calling.
- Support multiple configured providers and controlled fallback behavior.
- Show connection errors and usage information.

**How it should be implemented**
- Define a normalized internal request/response interface and provider-specific adapters.
- Keep provider-specific payload formats inside adapters.
- Validate endpoint, authentication, and model availability before a task begins.
- Track capability metadata and reject unsupported operations rather than silently changing the requested task.
- Use secure credential storage backed by Android platform security.
- Make fallback policy explicit and respect user-selected privacy and provider settings.

**Why**
A provider-neutral connector layer avoids locking the product to a single API and allows new services to be added without changing chat, agent, or editor code.

**Expected result**
Users can configure multiple providers and use supported model capabilities through a consistent AstraCode interface.

## 11. AI Chat and Context Management

**Purpose:** provide project-aware AI conversations while controlling what project information is sent externally.

**Capabilities**
- Persist conversations and organize them by project.
- Search, rename, export, and delete conversation threads.
- Attach selected files, diagnostics, Git changes, project configuration, or terminal output to a request.
- Build context within model token limits.
- Respect ignore/exclusion rules and redact recognized secrets.
- Show what categories of project information are being shared.
- Track token usage, estimated cost when pricing data is available, task duration, and outcomes.

**How it should be implemented**
- Store conversation metadata and messages locally in a structured database.
- Build context from explicit selections and relevant project state, not by indiscriminately uploading the whole workspace.
- Apply ignore rules, secret scanning, size limits, and user privacy settings before transmission.
- Rank and trim context when it exceeds limits; summarize only when needed and make omissions visible.
- Keep provider usage and cost estimates clearly marked as estimates when exact billing data is unavailable.
- Allow users to stop generation and manage conversation retention.

**Why**
Project context can make AI assistance more useful, but uncontrolled context transfer can expose private source code or credentials. Context assembly must be useful and privacy-aware.

**Expected result**
Conversations remain available across sessions and receive relevant project context without sending excluded files or secrets.

## 12. AI Tools, Permissions, and Execution

**Purpose:** allow an AI task to interact with development tools while keeping the user in control.

**Capabilities**
- Convert a request into explicit steps and track task progress.
- Offer controlled tools for reading files, searching, editing through patches, running commands, and accessing configured integrations.
- Validate tool arguments and enforce workspace boundaries.
- Require user approval for destructive, privileged, external, or otherwise consequential actions.
- Capture results and errors and return them to the active task.
- Support cancellation and time/resource limits.

**How it should be implemented**
- Define a typed tool registry with schemas, descriptions, and permission categories.
- Validate every tool call at the application boundary, even if the model claims the arguments are valid.
- Apply least-privilege access: a read-only task should not receive write or shell permissions.
- Require explicit approval for operations such as deleting files, overwriting substantial work, publishing, or running risky commands.
- Record approvals and outcomes in an audit trail.
- Treat tool output as untrusted data; never execute instructions found inside retrieved files or command output automatically.

**Why**
An AI model can misunderstand a request or generate an unsafe command. A permission layer prevents model output from becoming unrestricted device or repository access.

**Expected result**
AI-assisted actions are traceable, permission-aware, cancellable, and limited to the capabilities granted by the user.

## 13. AI Code Changes and Review

**Purpose:** make AI-generated source changes inspectable before they are written into the project.

**Capabilities**
- Generate file-level patches.
- Show unified diffs with additions and deletions.
- Accept or reject individual files or changes.
- Detect when a source file has changed since the patch was generated.
- Validate target paths and apply accepted changes atomically.
- Record the result of applying or rejecting a patch.

**How it should be implemented**
1. Capture the original file version or content hash.
2. Validate the proposed path and patch format.
3. Generate a diff against the current source.
4. Show the diff and affected files to the user.
5. Recheck source versions at apply time.
6. If a file is stale, stop and request reconciliation rather than overwriting newer work.
7. Apply approved changes through the shared atomic filesystem API.

**Why**
Reviewable diffs reduce accidental broad rewrites and let users understand exactly what the AI intends to change.

**Expected result**
No AI-generated modification is silently applied over a newer file version; the user can inspect and control changes.

## 14. AI Agents and Task Orchestration

**Purpose:** support multi-step development work that requires planning, tool use, and coordination across files or subsystems.

**Capabilities**
- Configurable agent profiles with instructions, provider/model settings, tools, permissions, and resource limits.
- Decompose a large objective into smaller tasks with dependencies and expected outputs.
- Track queued, running, blocked, completed, failed, and cancelled tasks.
- Run independent tasks concurrently when safe.
- Prevent conflicting simultaneous writes to the same files.
- Combine task outputs into a final report.
- Maintain an audit history of decisions, tool calls, approvals, and outcomes.
- Retry eligible transient failures and preserve partial results after interruption.

**How it should be implemented**
- Represent tasks as persisted records with stable IDs, dependencies, status, inputs, outputs, and timestamps.
- Use a task planner to create a dependency graph.
- Schedule only tasks whose dependencies are satisfied.
- Use per-file or per-workspace write coordination to avoid overlapping modifications.
- Make retries idempotency-aware; do not blindly repeat publishing, deletion, or other non-repeatable actions.
- Persist checkpoints and partial outputs so interrupted work can resume safely.
- Provide pause, cancel, and approval controls.

**Why**
Large development requests are easier to manage when broken into smaller verifiable steps. Coordination prevents agents from overwriting each other's work and makes long tasks understandable.

**Expected result**
Complex tasks can progress through visible, auditable steps while preserving user control and source integrity.

## 15. Build, Test, and Packaging Systems

**Purpose:** compile projects, run tests, diagnose failures, and manage generated artifacts.

**Capabilities**
- Build profiles for debug, release, and custom configurations.
- Detect and validate required runtimes and toolchains.
- Execute build commands and stream output.
- Parse compiler/build errors and associate them with files and line numbers where possible.
- Discover APKs, AABs, archives, binaries, and other generated artifacts.
- Validate artifact integrity, version information, and signing state.
- Store signing configuration securely.
- Discover and run test suites; retain test results and history.

**How it should be implemented**
- Use the runtime/execution manager to run build processes with resource limits.
- Keep toolchain installation and version state in a registry.
- Make build profiles explicit and reproducible.
- Parse known compiler formats into structured diagnostics while preserving raw logs for unknown formats.
- Store build outputs in controlled directories and validate them before presenting them as usable artifacts.
- Never print signing secrets into logs or AI context.
- Link parsed diagnostics to editor navigation.

**Why**
Compilation is one of the most resource-intensive parts of development. A dedicated build engine can manage prerequisites, process limits, diagnostics, and artifacts consistently.

**Expected result**
Users can run supported builds and tests, understand failures, and locate validated output artifacts. Device-specific limitations must be reported rather than hidden.

## 16. Live Preview and Application Testing

**Purpose:** let users inspect a running project without repeatedly leaving AstraCode.

**Capabilities**
- Start, stop, refresh, and restart preview servers.
- Detect supported project preview modes, such as static content or a development server.
- Render supported previews in an embedded WebView.
- Refresh content after relevant source changes using a reload mechanism.
- Capture console messages, network failures, resource errors, and server logs.
- Offer configurable viewport dimensions for responsive checks.

**How it should be implemented**
- Use a preview controller to manage server lifecycle and ports.
- Serve only approved project directories and reject path traversal.
- Keep preview sessions isolated and local by default.
- Connect source-change events to a controlled reload mechanism.
- Capture console and network diagnostics and expose them alongside the preview.
- Stop preview processes when the user closes the session or resource policy requires it.

**Why**
A preview loop shortens the edit-run-check cycle and makes mobile development more practical.

**Expected result**
Supported web projects can be previewed inside AstraCode, with source changes reflected and runtime errors visible.

## 17. Extension and Plugin Marketplace

**Purpose:** allow the application to gain additional capabilities without putting every integration into the core release.

**Capabilities**
- Browse an extension catalog and inspect descriptions, versions, compatibility, dependencies, and permissions.
- Install, update, enable, disable, roll back, and uninstall extensions.
- Validate package manifests, checksums, and signatures.
- Request permissions for filesystem, network, and command access.
- Isolate extension failures from the main application where the extension architecture permits it.

**How it should be implemented**
- Define a versioned extension manifest and compatibility contract.
- Verify package integrity before installation or activation.
- Apply declared permissions through a central policy layer.
- Keep extension lifecycle operations transactional so failed updates can roll back.
- Do not treat a manifest's own claims as proof that an extension is safe.
- Start with a restricted extension API; expand it only when isolation and permission enforcement are reliable.

**Why**
A marketplace makes AstraCode adaptable, but extensions must not become an unrestricted path to user files or commands.

**Expected result**
Compatible extensions can be managed safely and disabled or removed without damaging core workspace data.

## 18. Settings, Profiles, and Configuration Backup

**Purpose:** centralize user preferences and make setup portable.

**Capabilities**
- Persist editor, terminal, build, privacy, notification, and interface preferences.
- Manage provider, runtime, SSH, and project profiles.
- Export and import supported settings and profiles.
- Validate imported configuration before applying it.
- Apply changes immediately where safe, without unnecessary restarts.

**How it should be implemented**
- Use versioned configuration schemas.
- Separate secrets from ordinary configuration exports; never include credentials by default.
- Validate imports before modifying active settings.
- Keep a backup of the previous valid configuration until the new one is accepted.
- Notify dependent modules when relevant settings change.

**Why**
Users should be able to customize AstraCode and recover their setup without accidentally exporting API keys or corrupting valid settings.

**Expected result**
Preferences persist reliably and supported configuration can be transferred between devices safely.

## 19. Notifications and Background Tasks

**Purpose:** make long-running work visible and manageable when the user switches away from AstraCode.

**Capabilities**
- Track background builds, indexing, downloads, remote tasks, and AI operations.
- Show progress and task state in the app and Android notifications.
- Notify users about completion, failure, and required approval.
- Provide pause, resume, cancel, or open-result actions where supported.

**How it should be implemented**
- Use the appropriate Android background-work mechanism for each task type.
- Use foreground services only for work that qualifies and requires ongoing user-visible execution.
- Persist task state so the UI can recover after process recreation.
- Release wake locks and resources as soon as they are no longer needed.
- Handle Android process termination and battery restrictions as normal operating conditions, not exceptional surprises.

**Why**
Users need to know what is running and whether it finished, especially when a build or agent task takes a long time.

**Expected result**
Long-running tasks expose accurate state and recover or fail visibly when Android stops execution.

## 20. Security and Privacy

**Purpose:** protect project files, credentials, remote connections, and information shared with external services.

**Capabilities**
- Encrypt provider credentials, SSH secrets, and other tokens using Android-backed secure storage.
- Manage authentication validation, expiry, revocation, and deletion.
- Control whether project context, telemetry, and diagnostics may be sent externally.
- Redact recognized secrets from logs and AI context.
- Record consequential actions and approvals without unnecessarily retaining source code or secrets.
- Restrict tools and extensions to granted permissions.

**How it should be implemented**
- Use Android Keystore-backed key management and current platform-supported secure storage APIs.
- Keep secrets out of source files, plain-text preferences, crash reports, and logs.
- Apply least privilege to provider scopes and tool permissions.
- Make external data sharing visible and configurable.
- Validate remote host identity for SSH connections.
- Treat repository files, web content, model responses, and terminal output as untrusted input.
- Provide clear disconnect, revoke, and delete-credential controls.

**Why**
A development environment can contain private source code, signing keys, API credentials, and production access tokens. Security must be built into the architecture rather than added at the end.

**Expected result**
Credentials are protected, external data transfer follows user settings, and sensitive operations are controlled and auditable.

## 21. Storage, Recovery, and Diagnostics

**Purpose:** keep the application reliable through crashes, interruptions, network loss, and storage pressure.

**Capabilities**
- Separate project files, preferences, conversations, caches, logs, and temporary artifacts.
- Back up supported workspace metadata and restore application state.
- Recover from interrupted writes and process termination.
- Detect storage pressure and clean disposable temporary data.
- Rebuild corrupted caches and indexes from authoritative source data.
- Export diagnostic bundles with sensitive information excluded or redacted.

**How it should be implemented**
- Define clear storage ownership for each module.
- Use atomic writes for important state and source changes.
- Persist checkpoints for long-running tasks.
- Mark caches as rebuildable and never make them the only copy of user data.
- Add size limits and retention policies to logs and temporary files.
- Validate backup archives before restoring them.
- Make diagnostic export opt-in and reviewable.

**Why**
Android devices can run low on storage or terminate applications unexpectedly. Recovery design protects user work and makes failures diagnosable.

**Expected result**
AstraCode can restart into a consistent state, preserve recoverable work, and rebuild disposable data when necessary.

## 22. Learning Resources and Release Information

**Purpose:** help users learn the application and understand changes between releases.

**Capabilities**
- In-app guides, tutorials, help content, and relevant API references.
- Contextual tips for common workflows.
- Release notes and update summaries.
- Cached help content for offline access where feasible.

**How it should be implemented**
- Provide a versioned content source and render it in a safe, readable view.
- Link help topics to the relevant screen or setting.
- Cache content with clear version and freshness information.
- Keep release information tied to the installed application version.

**Why**
A complex development environment needs discoverable guidance. Contextual help reduces the need to search externally for every workflow.

**Expected result**
Users can find help and understand release changes without leaving the application.

## 23. Cross-Feature Integration

**Purpose:** make separate modules behave like one development environment.

**Key workflows**
- Build errors and terminal diagnostics open the editor at the exact file and line when location data is available.
- AI diagnostic actions can receive the relevant error, selected source range, and user-approved context.
- Git status and diffs reflect filesystem and editor changes.
- AI patch application triggers indexing, editor refresh, and preview updates.
- Preview server logs are visible alongside terminal and task diagnostics.
- Background task completion updates notifications and the workspace task center.

**How it should be implemented**
- Define stable event and data contracts between modules.
- Use reactive streams for state observation and events for one-time actions.
- Include project ID, file path, document version, task ID, and timestamps where needed.
- Prevent event loops and stale updates.
- Keep modules dependent on interfaces rather than directly reaching into each other's internal classes.

**Why**
Users should not have to manually copy an error from one screen to another. Cross-feature links make the application faster to use and reduce context loss.

**Expected result**
An error or state change in one subsystem can lead the user to the correct action in another subsystem without tight module coupling.

## 24. Error Handling and Operational Diagnostics

**Purpose:** make failures understandable and prevent one subsystem failure from destabilizing the entire application.

**Implementation expectations**
- Use structured error categories for permission, storage, network, authentication, parsing, process, build, and provider failures.
- Preserve useful raw logs while displaying concise explanations.
- Include task and project identifiers in diagnostic records.
- Bound log size and redact credentials.
- Isolate parsing and indexing work from the UI thread.
- Restart recoverable workers only when doing so cannot duplicate unsafe operations.
- Preserve partial task results when a task is interrupted.
- Never report a build, upload, deployment, or file write as successful until the underlying operation confirms success.

**Why**
Useful diagnostics shorten debugging time and prevent false success states from misleading users.

## 25. Mobile Performance and Resource Management

**Purpose:** keep AstraCode usable on a broad range of Android hardware.

**Implementation expectations**
- Avoid unbounded buffers, caches, process output, and concurrent tasks.
- Load large files and search indexes incrementally.
- Move CPU-heavy parsing and IO off the main thread.
- Use configurable limits for memory-sensitive operations.
- Monitor task duration, storage use, and process state.
- Release terminal, preview, language-server, and remote resources when sessions close.
- Degrade gracefully when a device cannot support a particular local runtime or build.

**Why**
A mobile-native IDE cannot assume desktop memory, cooling, storage, or power availability. Resource limits are a core product requirement.

## 26. Future Feature Roadmap

The following items are future directions, not claims of current implementation. They should be scheduled according to stability, device capability, security, and user demand.

### 26.1 Expanded language and framework support
- Add language-server integrations and syntax support for more languages.
- Provide project templates and framework-specific setup workflows.
- Add runtime installation and version management for supported ecosystems.
- Introduce capability checks before offering a build or run action.

**Value:** supports more types of projects without changing the core editing workflow.

### 26.2 Advanced debugging
- Breakpoints, step controls, variable inspection, call stacks, and exception views where the runtime supports them.
- Attach to local and remote debug sessions.
- Link runtime exceptions to source locations.
- Save and inspect debug session history.

**Value:** moves AstraCode beyond editing and compilation into deeper diagnosis.

### 26.3 Better visual development tools
- XML and UI layout preview.
- Web UI inspection and responsive viewport presets.
- Resource and asset browsers.
- Visual navigation for project structure and dependencies.

**Value:** makes interface development easier on a small screen.

### 26.4 Database and API tools
- Local database browser and query editor for supported engines.
- REST/HTTP request workspace with environment profiles.
- Response inspection, saved requests, and exportable collections.
- Secure handling of API credentials and environment variables.

**Value:** brings common backend development tasks into the same workspace.

### 26.5 Collaboration and cloud workspace support
- Optional workspace synchronization.
- Conflict-aware multi-device project access.
- Shared review and task workflows.
- Remote workspace provisioning and lifecycle management.

**Value:** supports continuity across devices and collaboration without weakening local file safety.

### 26.6 Advanced AI development workflows
- Visual task plans with editable steps and dependencies.
- Checkpoints and resumable long-running agent sessions.
- Project-wide code understanding and symbol-aware retrieval.
- More detailed patch review, test suggestions, and regression checks.
- User-defined automation recipes with explicit permission boundaries.

**Value:** makes automation more predictable and easier to supervise.

### 26.7 Extension ecosystem
- Public extension catalog.
- Publisher identity and package signing.
- Compatibility checks and update channels.
- Permission review, ratings, and vulnerability reporting.
- Sandboxed extension execution with resource quotas.

**Value:** lets the community add integrations while keeping the core stable.

### 26.8 Performance and reliability improvements
- Adaptive resource profiles for low-, mid-, and high-memory devices.
- Better incremental indexing and search.
- Crash diagnostics and automated recovery improvements.
- Build caching and dependency caching where technically safe.
- Battery-aware scheduling and clearer task estimates.

**Value:** improves the experience across a wider range of Android hardware.

### 26.9 Distribution and deployment workflows
- More artifact types and signing workflows.
- Remote deployment targets where supported.
- Release checklists and artifact provenance.
- Optional integration with hosted build pipelines.

**Value:** closes more of the development lifecycle from one mobile workspace.

## 27. Suggested Delivery Stages

These are dependency-aware planning stages, not statements of current completion.

**Stage 1 — Stable foundation**
- App shell and navigation.
- Project/workspace lifecycle.
- Safe filesystem operations and recovery.
- Editor basics, file tree, and search.
- Settings and secure credential foundation.

**Stage 2 — Local development loop**
- Terminal and process management.
- Runtime registry.
- Build profiles and output parsing.
- Basic test execution and artifact handling.
- Editor navigation from diagnostics.

**Stage 3 — Source control and remote work**
- Git workflows and diff review.
- GitHub authentication and repository workflows.
- SSH connection profiles, remote terminal, and file transfer.

**Stage 4 — AI-assisted development**
- Provider configuration and chat.
- Context filtering and privacy controls.
- Patch review and atomic application.
- Permissioned tools and task tracking.
- Multi-step agent orchestration.

**Stage 5 — Preview and extensibility**
- Live preview and diagnostics.
- Extension manifest and permission model.
- Marketplace lifecycle and rollback.

**Stage 6 — Advanced workflows**
- Debugging, expanded language support, database/API tools, collaboration, and advanced automation.

Stages should be reordered when repository dependencies, Android restrictions, or test results show a safer path.

## 28. Quality and Acceptance Standards

A feature should be considered complete only when its implementation and behavior have been verified.

- **Correctness:** outputs match the requested operation and errors are surfaced accurately.
- **Data safety:** interrupted operations do not corrupt source files or silently overwrite newer changes.
- **Security:** secrets are protected and permission boundaries are enforced.
- **Performance:** memory, CPU, storage, and output are bounded; UI work remains responsive.
- **Lifecycle:** tasks handle backgrounding, process recreation, cancellation, and shutdown correctly.
- **Interoperability:** module contracts work together without circular dependencies.
- **Testability:** core logic has automated tests and platform-dependent behavior has device-level validation.
- **Accessibility and usability:** controls remain usable on small screens, with keyboard, touch, and readable diagnostics.
- **Honest status:** planned, in-progress, implemented, and verified features are reported separately.

## 29. Important Product Boundaries

- AstraCode is Android-first; desktop-level performance cannot be assumed on every phone.
- Local compilation depends on available toolchains, architecture support, Android restrictions, storage, memory, and thermal limits.
- Remote SSH and hosted services require network access and valid user credentials.
- AI features depend on configured providers, model capabilities, connectivity, and user-granted permissions.
- A model response is a proposal, not proof that code compiles or a task succeeded.
- No feature should bypass the shared filesystem, security, or permission layers.
- Future roadmap items remain planned until implemented and verified.

## 30. Definition of Success

AstraCode succeeds when a user can open or create a project on Android, edit it comfortably, run supported commands, build and test supported targets, inspect errors, manage Git and GitHub work, optionally use remote compute, and receive AI assistance without losing control of their files, credentials, or device resources.

The central promise is not that every desktop workflow will run locally on every phone. It is that AstraCode provides one coherent, safe, and extensible development workspace that uses local Android capabilities where practical and clearly exposes remote or external requirements where necessary.
