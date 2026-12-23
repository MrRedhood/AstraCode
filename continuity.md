# AstraCode — Development Continuity

Updated 2026-12-21

## 0.12.0 · AstraBot and Android development tools

### Chat

- AstraBot is AstraCode’s original robot avatar. A live card above the composer shows the active model or team, current action and latest completed tool result. It distinguishes streamed code, pending permissions, execution and completion. Command captions omit arguments. The saved action list and changed-file links remain available after the turn.
- The robot has 15 states including blinking, thinking, confusion, an idea, scanning, reading, coding, terminal use, skill use, building, waiting, speaking, celebrating, waving and teamwork. Older replies use a still avatar. The separate 15 activity animations shuffle without replacement or an immediate repeat at the boundary. System animation settings control motion. The model selector also animates name changes.
- For API and CLI chat, the active thread indexes up to the existing 200 saved messages. Reopening a thread rebuilds the index from the local database on the next send. Each turn includes recent messages, an early request and keyword matches. Tool follow-ups use a smaller history. Retried prompts, other threads, raw activity logs and attached file bytes stay out of the index.
- In Chat → Tools, **Search this chat** lets the model request relevant passages, a message list or a specific 3,800-character page. It follows the read permission. When enabled, long text requests are shortened after the first call. The model can request more of the current text during that turn. Deleting messages removes them from subsequent lookups. This is local retrieval. Models still receive and can bill for transmitted text and media. Website chats manage their own history.

### Explorer

Tap a folder to expand or collapse it. Tap its open-folder icon to enter it for creation, filtering and bulk operations. The overflow icon inspects a row and long press opens its actions. File taps open the editor or the existing archive flow. The tree keeps its open paths while switching screens within a workspace. The separate project tree uses the same tap gesture and filters reserved paths.

### Development

- **Visual → New Android layout** adds six view types. Tap a row to edit its label. Drag a handle or use Up and Down to reorder. Preview the design, inspect its XML and save a vertical layout under `app/src/main/res/layout`. The preview is approximate. Wire the layout into the app separately. Existing screenshot iteration and saved Compose source previews remain available.
- **Preview → Web → Local scripts → Test page** runs up to 16 steps on a network-blocked local preview. Use `Fill query Mars`, `Tap Search` and `Expect Mars` on separate lines. Fill takes an element ID. Tap requires a unique button or link. The optional model planner shares the goal, control metadata and selected skills after review. Confirm the generated steps before running. A failed check can prepare a repair request in Develop.
- **Workbench → Builds → Hybrid build and test** checks tools for the selected profile, records a local baseline if available, or presents a transfer for a configured SSH or container worker when tools are missing. It never silently uploads sources on build failure. Worker prerequisites and file restrictions from 0.11.0 still apply.
- **Workbench → Project → Include related terms** ranks symbol and path matches using a small built-in vocabulary. **Maintenance** lists merge markers, dependency version issues, code markers and estimated branch counts. Enable a daily read-only scan while the project is open and idle. The documentation action generates `docs/ASTRACODE.md` from saved declarations and dependency references.
- **Merge proposals** use a configured API model and selected skills. Review the proposed diff and configured test command. Failed tests trigger a restoration attempt that checks for intervening edits. Review source history after an interruption. Staging and committing stay manual.
- **Snapshots** provides five named, encrypted restore points for eligible text sources. Compare before restoring. Files created later are kept unless you explicitly select the Trash option. Changes use the existing permission checks, checkpoint and transaction journal. Keep a separate backup of binaries, signing material, large files and other excluded data.
- **Agents → Timeline** replays recorded project events with scrubbing and three speeds. It does not re-execute commands. Missions can assign temporary specialist roles to workers. **Debate** uses two different configured API workers and a selected judge for five model requests. Only the entered topic and their responses are shared. The marketplace includes a documentation search recipe for Android and Kotlin.
- **Services → API explorer** imports up to 250 operations from a local OpenAPI 3 or Swagger 2 JSON document. Supply your own HTTPS origin, complete path parameters, review a request, or generate a Kotlin request builder. The GraphQL client accepts JSON variables. The WSS tester sends an optional text frame and waits for one reply. Use test data.

### Remaining coverage

Full Android Studio Compose rendering, general browser automation in signed-in external sessions, embedding-based code search, provider-side prompt cache guarantees and scheduled scans while the app is closed remain outside this build. Multi-agent development still uses disjoint file assignments with coordinated writes. Dedicated container workers require a compatible host. The installable builds are for development and testing. Physical-device installation, live model calls, public API connections and remote worker execution need integration testing.

### 0.12.0 verification

The build passed 421 JVM tests, 31 Python checks and repository validation. The instrumentation suite compiled. Android resource tools compiled and linked a layout exported by the builder. Seven local browser actions ran against a simulated DOM. A generated Kotlin client compiled, and the toolchain probes handled both missing and available Java installations.

Both development APKs use version code 14, target SDK 28 and the matching 0.11.0 package IDs and signing certificate. The APKs passed archive integrity, signature, alignment, ABI payload and compiled feature checks. No physical device or emulator was connected.

## 0.11.0 · Android Workbench

Open a project, choose Build and tap **Workbench** in the top row. A saved local project is recommended. File writes use the project journal and existing tool permissions. Keep test accounts, keys and production data out of public recipes, command text and source files.

### Project

- **Project map** scans the saved text sources accepted by the existing checkpoint system. Search declarations, methods, database tables or routes. Tap Open for the source location or Impact for referenced files, estimated callers and downstream tests. Matching is lexical and can miss aliases or infer false links. The graph caps declarations and links to bound phone memory. Re-scan after changes.
- Missions receive relevant relationship hints and record impact before committing edits. **Feature builder** prepares a coordinated goal with acceptance criteria for the existing mission planner. Start in Develop after reviewing the target, team and budget.
- **Architecture guardian** accepts forbidden path pairs such as `domain/ -> ui/`. Save and scan, then opt into returning new violations to the planner before the batch is written. Existing violations remain visible.
- GitHub imports now scan the unpublished clone before opening it. Cancelling removes only the new temporary workspace. Check the compatibility report for SDK levels, required hardware, screens, host-specific commands, native builds, installation hooks, missing or unpinned manifests and wrapper configuration. This static scan does not install dependencies or execute the imported project.

### Builds

- **Development profiles** cover Android Native, Flutter, React Native, Web Full Stack and Python Backend. Profile choices keep commands, expected output and per-project tool home overrides. Applying a profile adds matching installed skills and enables role routing for configured API workers. A mission still asks before sharing with a team. Android, Node and Python have dedicated mission checks. Use Custom for other commands. Flutter and React Native starters use the installed CLI or npm and may download packages. The Python starter needs its requirements installed.
- **Recorded builds** store SHA-256 hashes of eligible sources, dependency manifests and a fresh artifact, plus commands and observed tool versions. Reproduce checks the baseline before running and reports differences. This is a comparison of recorded inputs and outputs, not a guarantee of deterministic builds. Gradle signing, timestamps, generated files and binaries outside the source scan can affect results.
- **Workers** run in a temporary directory on a trusted SSH host or in a disposable Podman or Docker container where the runtime is available. For a remote container specify both host and image. Use a pinned image with sh, tar and project tools. SSH needs key-based access, a verified host key and a server with sh and tar. Review the transfer manifest. Only eligible text and Gradle wrappers travel. Other binary assets need separate staging. The result is written under build/astracode and hashed. Commands without a container have the worker account’s privileges. Use disposable hosts and test credentials.

### Agents

- **Marketplace** offers curated recipes plus JSON import, public HTTPS preview and export. There is no central publishing service. Actual tools and grants come from the validated recipe. Trust is local and separate. Review steps, install referenced skills and check permissions before enabling a recipe.
- **Workflow** stores named sequences with earlier prerequisites, explicit approval gates and optional AI result review. A failed prerequisite skips its dependent steps. Independent steps remain eligible. Review can send redacted output and selected skills to the chosen API model after approval.
- **Benchmarks** send one synthetic probe per configured API model. File creation and tool responses are scored without executing model output. **Memory** is opt-in and keeps up to 32 previous failures with verified repair excerpts. Relevant excerpts can be sent in later missions. **Timeline** searches up to 500 recent project events in encrypted records.

### Devices

- Pair authorized test devices in Analyze and discover them in Workbench. The **recorder** captures taps performed through its unique visible label picker and explicit Expect assertions. It does not listen to global touches. **Test matrix** launches the installed package and replays the checks on up to eight devices in order. Adjust command limits for larger runs.
- **Performance** collects available CPU, memory, frame timing, crash-log counts and optional restart time. Samples can be sent for model analysis after review. **Files** lists folders and reads text under a debuggable app’s private files directory using ADB run-as. Device support depends on Android version and debugging permissions.

### Services and quality

- **Backend** creates a Flask and SQLite starter with account registration, expiring sessions, private CRUD records, tests and a deployment example. Read the generated README and review dependencies, rate limiting and hosting before going live. No infrastructure is provisioned.
- **Firebase** supports an anonymous or email/password read of shallow Realtime Database keys. **Supabase** supports an anonymous or email/password table preview using a publishable key. The credentials are form inputs and are not saved to the profile. **API workflow** saves up to 12 ordered requests on one HTTPS origin, supports ID substitution such as `{{previous.id}}`, and stops on unexpected status. Use synthetic data. Earlier remote changes cannot be undone automatically.
- **Translations** compares default and localized strings.xml files, extracts simple XML layout literals and checks format placeholders before writing. **Accessibility** flags likely image label, touch target, keyboard focus and contrast issues in supported XML and simple Compose patterns. Review these estimates with actual devices and assistive technology.

### 0.11.0 verification

The suite reports 406 JVM tests and 31 Python checks passing. The Workbench tests cover graph traversal and cycles, architecture and compatibility findings, profile selection, build input comparisons, agent sharing, dependency validation, learning, device parsers, API sequences, template protection, accessibility and localization. The generated Node starter passed an offline build and HTTP test. Flask tests passed with the original and renamed resources. The compiled worker script transferred a sample file to a temporary loopback SSH server, ran a command and returned identical bytes. Android instrumentation tests compiled, including workflow failure handling and project persistence.

Live Android interaction, model scoring, signed-in Firebase and Supabase requests, non-local workers, container runtimes, and Flutter and React Native environments need integration testing. The direct development APK uses a different debug certificate from 0.10.0. Keep backups and use the preview package for side-by-side evaluation.

## 0.10.0 · Autonomous missions

Open a trusted private project with Terminal at its root. Select an API model or configured CLI, leave Plan mode, type a goal in Chat and tap **Mission**. The commands `/mission` and `/auto` also open Develop. Review the target, criteria and resource limits, then tap **Start mission**. Website sessions remain interactive only.

- **Targets** include Android APK, APK + AAB, Node.js, Python and custom shell commands. A new empty Android project gets the Kotlin starter, a unique ID and the bundled Gradle wrapper. Android expects a single application module with standard debug output names. Use Release signing for upload keys and Play builds.
- **Setup** checks installed tools first. The direct build can install missing packages after opt-in, including JDK 17, SDK 36, AAPT2, Gradle when a wrapper is absent, ADB for device tests, Node.js or Python. Review the SDK license first. Package and dependency downloads require network access and compatible repositories. The side-by-side preview lacks the direct package manager.
- **Agents** plan up to four disjoint assignments and pass file changes to dependent tasks. Up to three workers run in parallel. Configure role routing to use separate models. Each call can request up to two additional selected skills. The coordinator validates paths and uses the project’s existing access controls to apply edits. CLI programs have their own permissions.
- **Recovery** saves the plan, completed groups, pending edits, remaining call and command budgets, diagnostics and evidence in encrypted project records. Resume checks the source snapshot and settings. Automatic resume requires opt-in under Full Access and only restarts interrupted planning or worker stages. Inspect interrupted writes, device actions and shell commands before manually resuming. Discard clears the saved mission without reverting files. A foreground notification reports progress and offers Stop. Closing the project, Android process termination or resource limits can interrupt work.
- **Verification** reruns build and tests. Dependency errors may trigger one targeted Gradle refresh or npm cache check. Other failures return to planning up to the configured retry limit. Android requires a fresh signed debug APK, fresh passing JVM test reports and, for bundles, a fresh AAB with bundle metadata and a base manifest. Export buttons recheck artifact digests. Python uses unittest discovery. Node runs npm test. For custom commands use meaningful nonzero exit codes. A model reviews the diff and results against the criteria. Review can miss issues.
- **Device checks** require one authorized ADB device and separate confirmation. Leave the steps empty to test launch, add exact labels such as `Tap Settings` and `Expect Preferences`, or ask the reviewer to propose checks. Review each step before approving. The app checks foreground package, process and label matches, stores a screenshot under `build/astracode` and can share redacted crash excerpts. Use a test device and test data. The command limit includes setup probes and ADB steps.
- **Validation** on 2026-12-21 passed 387 JVM tests and 31 Python tests. These include mission state, command generation, reports, output integrity, device label selection and invalid model steps. The host also ran the Android mission commands against a temporary Kotlin starter with two inventory tests, built a signed debug APK and AAB, and checked that the compiled verifier accepted fresh results and rejected stale reports. Android instrumentation tests compiled, including an interruption between dependent workers. Live provider accounts, Android hardware, background lifecycle, package installation and ADB interactions still need device testing.

## 0.9.0 · Plan mode and Android development tools

### Chat

- Choose an API model. Tap **Plan** beside the permission control. The selected project stays in read-only planning mode across restarts, including under Full Access. Only enabled file reads, source and dependency search, build-log reads, archive inspection and skill lookup are available. No terminal, write, external web, delegation or recipe actions run in this mode. External CLIs control their own tools and are excluded. Web chats still run on the provider page.
- **Draft implementation** leaves Plan mode and puts a follow-up in the composer. Review permissions and send it to proceed. A plan alone never starts development.
- **Skills → Select all → Use for project** selects every installed skill for this project. Clear all, select individually or return to shared settings. New imports can be selected after installation. A relevance ranking fills an 18,000-character instruction budget and lists additional selected skills by name and ID. Leave Read skill enabled to let chat request additional instructions. Large directories still consume model context. Review imported instructions before enabling them.

### Development and debugging

- **Develop** has an architect report, error explanations, refactoring goals and debug-and-test runs. Import text crashes under **Analyze** and jump to matched project frames. A repair goal goes to Develop for review. Commands, tests and app launches still require an accessible toolchain and suitable test device.
- The coordinator schedules up to four file-disjoint assignments by dependency, hands diff excerpts to later groups, checks stale sources and commits reviewed revisions through the existing journal. Isolation covers assigned file outputs. External tools and shell commands share the project. Command limits and text token estimates complement time, memory, battery, parallelism and model call limits. Estimates count text bytes divided by four and can overshoot on the final reply.
- Replay explicitly reviews the latest build and test commands in the current session. Replaying commands can change files. The app never replays arbitrary past writes or approvals.
- **Source tools → AI completion at cursor** proposes an insertion with a diff and checks the active buffer before applying it. **Visual** already supports reference comparison and iterative layout repair.

### Testing and inspection

- **Analyze** includes wireless ADB pairing, connect, list and disconnect. Use an authorized IPv4 device and the appropriate pairing and connection ports. Install Android tools first. Existing smoke tests launch an app and capture an image. **Preview → Built app** handles APK installation and opening.
- **Browser → Developer tools** captures recent request paths and console messages while open. Use **Preview → Web** for live reload and local element inspection. Enable local scripts only for a trusted project, then tap Pick element and the target. Prepare an AI task to review the selected layout details and requested change. The preview stays network-isolated.
- The HTTPS tester supports public endpoints, JSON request bodies and optional bearer auth. SQLite browsing reads the original snapshot. SQL runs on a separate temporary copy. Export it to keep edits. Use closed, trusted database snapshots with no pending WAL writes.

### Release

- **Build → Version, manifest & Play preparation** checks a module against an editable target SDK minimum. Simple literal version declarations, manifest permissions, non-exported components and generated vector and adaptive icons are editable via preview and checkpoint. For computed Gradle values, flavors and complex manifests inspect the merged release output. Store drafts use Git subjects, activity and app description. Capture screenshots via the device tools and review the listing before publishing.
- **Release signing** can store the password-protected keystore in the device-local encrypted project vault. Keep a separate exported backup and password. App removal or loss of device keys can make the vault inaccessible.
- **Analyze → APK & AAB inspector** reports compressed sections, largest files, permissions and sampled DEX and native dependencies. Bundle permission data comes from the base manifest. Compare two builds in order. Optimization suggestions require verification against your own app. The checklist does not certify Play acceptance or publish anything.
- The optional Gradle flag `-PastraSideBySide=true` gives the preview a separate `com.astracode.preview09` identity. Preview data is separate and online Termux package installation requires the regular package.

## 0.8.1 · Chat, web providers and browser

- Open Chat → Qwen Web or DeepSeek Web. Sign in and type directly in the provider page inside Chat. No API key or clipboard transfer is required. Use the three-dot menu for sign-in help and optional third-party cookies. The website controls sign-in, limits and conversation history. Some sign-in methods may reject embedded browsers.
- Web pages have no bridge to AstraCode files, commands, credentials or native conversation history. For project actions, select an API or configured CLI model in the provider picker. The on-device model picker and runtime integration have been removed. Previous downloads are left untouched.
- Open Menu → Browser for search and HTTPS navigation. Project planner is now separate from Chat.
- For an API or CLI model, check Tools and select the desired permission level. Full Access preapproves enabled actions. Moderate asks per action. Custom preapproves selected groups. Terminal commands can use AstraCode's filesystem and network access. Disable risky tools when working with untrusted projects. Tool feedback uses redacted excerpts. Redaction cannot catch every secret.
- A short progress sentence can precede one structured file request. Commands and deletions require a standalone request. Incomplete or ambiguous tool requests can be retried twice. Chat records actions, groups changed files and asks for a Markdown summary. A turn stops at 12 steps. Previously displayed tool requests are never replayed. Resend the task to retry.
- The Isolated JavaScript tool runs a short self-contained calculation in its own AndroidX sandbox. It requires a compatible WebView with termination and heap limits. It never retries via the terminal.

## Android development and signing in 0.8.0

### Release

- Open a private Gradle project. Install the JDK, SDK and Android tools, then use Build → Release signing · AAB & APK. Choose a module and release variant. Build the unsigned artifact, generate or open an upload keystore, save a backup, sign, verify and export. Use the same password for the store and key. Keep the backup outside source control and save its password separately.
- Sign-in setup supports SHA-1 and SHA-256 fingerprints, the Base64 SHA-1 key hash and public certificate export. The separate Base64 private backup contains the encrypted keystore. Never paste it in chat or web settings. For Play-distributed apps, check the app signing certificate in Play Console. Upload the signed AAB to Play Console separately. The direct AstraCode runtime profile and the target SDK of projects it builds are independent.

### Develop and inspect

- Build and auto-fix checks the current build and tests before requesting edits. Team routing needs approval before sharing source with the configured workers. Parallel assignments must use separate files. Runs can retry temporary failures, review changes, record durations and optionally revert their own source writes on failure. A changed file stops automatic restoration. Review interrupted work before resuming. Shell side effects remain outside rollback.
- Generate tests, Find and fix bugs and Migrate project seed an editable development goal. Review code works with selected excerpts. Project health runs configured checks, Android lint and a default release output check. Dependency tools detect literal Gradle coordinates and project edges. An optional OSV request shares up to 100 direct Maven versions. Version catalogs and transitive dependencies need separate review.
- Three encrypted source snapshot slots support reviewed restore. Project checks show memory, disk, battery and usage totals. Cost estimates need provider pricing. Gradle cleanup targets old cached task outputs only. Source control checks staged signing material and offers a split diff. Visual layout jumps are approximate.
- Device tools require one authorized ADB test device. Launch tests install the debug app and capture evidence. AI app test requests review before sharing a text excerpt. It cannot explore arbitrary user journeys. SQLite browsing uses a read-only copy of a selected database. Export a consistent snapshot first.

### Verification and remaining work

- A Linux host built the Android starter and used the release signer to verify its AAB and APK. Check package installation, browser navigation, resource limits, device commands, web sign-in and a complete signing/export run on physical Android hardware before distribution. No provider accounts or Play Console credentials were used.

## Development, recovery and preview in 0.7.0

- Use Build → Preview built app or Preview → Built app. Select a signed standalone APK from build outputs or the file picker. Check its package, version and SHA-256 before choosing Install and launch. Android handles approval. This installs or updates the real app and leaves it installed. Launch build checks for an exact installed APK and launcher activity. Bundles and split packages need a standalone build first.
- Use Develop or /auto for a goal with shell build and test commands. Check the working directory first. A planner assigns separate files to workers. The selected model receives relevant source excerpts and redacted diagnostics. The run checks shell exit codes and can try up to three repairs. The time and request budgets limit new work. Stop from the notification or panel. Check saved state and resume manually after interruption.
- Inspect changes before reverting. Encrypted local checkpoints cover eligible text sources up to 512 KiB per file, 4 MiB total and 2,000 files. They exclude sensitive and generated files and cannot undo arbitrary command effects. Save drafts before batch edits. Resolve external conflicts before retrying recovery.
- Source tools include language-server rename where supported and project replacements. Analyze compares APK metadata, inspects direct DEX calls and finds possible source locations from stack traces. Dynamic calls may be missing. Visual shows a schematic view of common Compose or XML elements. Image comparison supports a reference and current screenshot. Automated retries need a working capture command and a model that accepts images.
- Check installed tools and package availability before using environment presets. GitHub Actions dispatch builds the selected remote ref. Commit and push local work separately. Review imported agent recipes and skill instructions before use. A changed recipe needs fresh trust for automatic permissions.

## Local agents, skills and GitHub in 0.6.0

- Work on the existing main branch. The 0.5.0 release was fast-forwarded to main at 2cf8338.
- Go to Agents → Local agents to run a specialist or create a recipe. Completion, failure or cancellation returns the agent to Ready. Commands use the terminal folder and installed toolchain. Project tools use the active workspace. Check the terminal folder before building, especially with Android document trees.
- Add one to six steps, one per line. For example, use LIST followed by READ {input}. A new file uses CREATE notes.txt => {input}. Commands run with app access. Every step must be enabled and goes through the project permission policy. A failed or declined step stops the recipe.
- Chat offers AGENT for a deterministic run and DELEGATE for a specialist using the selected model. Each parent turn can request up to two specialist turns of up to four tools each. The caller gets a redacted excerpt. No nested delegation. Models must follow the text protocol. The phone provides web access when online. Offline recipes can inspect files and archives, run installed commands and use downloaded instructions. They do not supply a local language model.
- Skills → Create skill or From GitHub saves instructions on this device. Select individual skills or all skills for project prompts. CATALOG and SKILL allow additional lookups on demand. SAVE_AGENT and SAVE_SKILL create new entries. IMPORT_SKILLS accepts a repository root URL or owner/repo and a comma-separated selection of folder names, paths or all. It reads ordinary SKILL.md blobs on the default branch. No repo scripts are installed or executed. Up to 100 per import, 200 Markdown documents and 8,192 instruction characters per skill. Check the import summary for failures.
- In Source control → GitHub connect a PAT with read access to the intended repositories. Repositories load after connection. New Project → Clone and Git → Fetch offer Public, Saved PAT and SSH key. SSH requires git, openssh and the registered noninteractive terminal key at ~/.ssh/id_ed25519. The host key is pinned. Fetch uses an isolated temporary checkout and updates remote tracking refs without merging. Check free space and mobile checkout limits. Live private repository access still needs a test with authorized account credentials.

An earlier verified baseline is [db0e220](https://github.com/MrRedhood/AstraCode/commit/db0e2200ccfdf8cb64a2621ad2b8df585bdb6759). It passed [50 Android 16 tests](https://github.com/MrRedhood/AstraCode/actions/runs/50291854638), [20 Android 8 tests](https://github.com/MrRedhood/AstraCode/actions/runs/50291854743), [module checks](https://github.com/MrRedhood/AstraCode/actions/runs/50291855010), [Python and JVM tests](https://github.com/MrRedhood/AstraCode/actions/runs/50291854696) and [debug assembly](https://github.com/MrRedhood/AstraCode/actions/runs/50291854655).

Requirements: [Project.md](Project.md)

## Android interface and activity on main

- The Home mark opens Chat and can be dragged. Set a display name under the hamburger menu → Settings → General. The five tabs open Home, Chat, Agents, Projects and Build. All project names, active models and file actions come from app state.
- New Project offers five local starters, an Android folder picker and a GitHub clone into a fresh private project. Cloning downloads history. The checkout accepts up to 12,000 ordinary files, 100 MiB total and 20 MiB per file. Links and submodules are unsupported. Inspect any downloaded scripts before running them.
- Large Android windows can dock the explorer, open files, use the code map and review terminal output or build problems. The smaller layout keeps the same project tree available from the folder button. Terminal, Quick Run and chat use bundled Termux Bash.
- Chat renders completed Markdown through CommonMark with table and strikethrough extensions. The conversation database records proposal events separately from completed actions. Tool records show available file names, search matches and timings. Tap Review command on a shell block and inspect the script before Run. Only linked, unchanged commands record a result on the source message. Arguments and output are excluded from activity.
- Under Chat → Provider connection, compatible OpenAI and Gemini accounts can opt into public reasoning summaries. Other models may provide no summary. Private reasoning, thought signatures and raw tool output stay out of the timeline. Provider support, CLI sign-in and complete phone builds still need live validation.
- The Android screenshot job captures fresh emulator screens with a disposable project. Compare on physical devices at different font scales before treating the supplied mockups as matched. Project.md remains a roadmap. In particular cloud collaboration, complete remote management and broad extension compatibility are still open.

## Status and evidence

[ab9ea88](https://github.com/MrRedhood/AstraCode/commit/ab9ea887034f26da5dacf596410addd9abf0be0a) passed [348 JVM and 31 Python checks](https://github.com/MrRedhood/AstraCode/actions/runs/50453988910), [30 Android 8 tests](https://github.com/MrRedhood/AstraCode/actions/runs/50453988906), [57 Android 16 tests](https://github.com/MrRedhood/AstraCode/actions/runs/50453988896), [Android CI](https://github.com/MrRedhood/AstraCode/actions/runs/50453988956) and [APK assembly](https://github.com/MrRedhood/AstraCode/actions/runs/50453989011). The emulator captures revealed a return to Home during resizing and low contrast in the isolated chat fixture. The follow-up preserves the active Compose window during size changes and sets a theme-wide foreground color. The screenshot job now checks for Explorer after expanding the editor.

[Project.md](Project.md) describes the target product. The table below separates code in the repository from outstanding verification. See [main branch runs](https://github.com/MrRedhood/AstraCode/actions?query=branch%3Amain) for each revision.

- [Android 16 UI tests](https://github.com/MrRedhood/AstraCode/actions/runs/50227588585) passed on the earlier chat, editor and build revision. [Android 8 instrumentation](https://github.com/MrRedhood/AstraCode/actions/runs/50285245001), [module tests and assembly](https://github.com/MrRedhood/AstraCode/actions/runs/50285245233) and [repository and JVM checks](https://github.com/MrRedhood/AstraCode/actions/runs/50285244941) passed at 9a44b35. This covers the Android cache path fix, journal privacy and Git commit on API 26.
- [8e5fbc2](https://github.com/MrRedhood/AstraCode/commit/8e5fbc29c9cad8abbf7881a11248a92ee0305ab5) passed [20 Android 8 device tests](https://github.com/MrRedhood/AstraCode/actions/runs/50286598290), [JVM tests and debug assembly](https://github.com/MrRedhood/AstraCode/actions/runs/50286598455) and [26 Python checks](https://github.com/MrRedhood/AstraCode/actions/runs/50286598356), including Android APK, CMake and Node builds on Linux. The [Android 16 suite](https://github.com/MrRedhood/AstraCode/actions/runs/50286598378) passed 49/50 with the new starter test timing out after tapping Files. The subsequent change places the tab bar in the Scaffold bottom bar, clear of transient messages, and checks both starter files on disk before tapping Files. The [Android 16 rerun](https://github.com/MrRedhood/AstraCode/actions/runs/50288709780) passed all 50 tests at 5d0cdff, including project creation, filtering and opening recovery from an editor. That revision also passed [Android 8](https://github.com/MrRedhood/AstraCode/actions/runs/50288709816), [Android CI](https://github.com/MrRedhood/AstraCode/actions/runs/50288709897), [Testing Systems](https://github.com/MrRedhood/AstraCode/actions/runs/50288709758) and [debug assembly](https://github.com/MrRedhood/AstraCode/actions/runs/50288709783).
- For the code-server round trip, create a fresh copy in Extensions, edit a file in the host, then open the saved original in AstraCode and choose Extensions → Review edits. The private cache tracks hashes from export. A missing cache or changed original requires a fresh copy. The editor checks the disk again before saving the accepted change. The two Termux bridge scripts are tested together under Linux with an edit fixture. The Android-to-Termux connection still needs device validation.
- [a0ded09](https://github.com/MrRedhood/AstraCode/commit/a0ded094a5c625c1a73bd177c03d6b621c48fc6a) passed [29 Python checks and the JVM suite](https://github.com/MrRedhood/AstraCode/actions/runs/50290194135), [Android 8](https://github.com/MrRedhood/AstraCode/actions/runs/50290194260) and [assembly](https://github.com/MrRedhood/AstraCode/actions/runs/50290194303). The [Android 16 run](https://github.com/MrRedhood/AstraCode/actions/runs/50290194263) passed the Web starter but missed a long press before rename. The follow-up uses visible entries for file actions, keeps gestures stable across saves and tests a dirty rename, the physical gesture and the reopened draft.
- The starter batch adds a new project chooser, an offline guide in Settings and removes two unused screens. File recovery is still reachable directly from Settings while editing. Opening a new starter allocates a separate private workspace. The Android starter uses the repository’s Gradle wrapper.
- Run `python3 -m unittest discover -s tools -t . -p 'test_*.py'` from the repository root. The offline Node.js starter passed through `local_build.py`. The C++ and Android starter checks need CMake with a C++ compiler and SDK 36 with a JDK respectively. A skipped check provides no device evidence.
- A host build cannot exercise Termux command authorization, hardware limits or vendor login. Test these on ARM64 Android with a disposable starter workspace before relying on a phone build for release.

## Chat and release 0.5.0

Version code 6 keeps the com.astracode application ID. Build the direct release with `./gradlew -PastraOnlinePackages=true :app:assembleRelease` and sign with the owner key. This variant targets API 28 for executable package support and lacks newer target-specific Android protections. Use the primary Android profile. The default Gradle configuration continues to target 36 with an offline catalog. Do not distribute CI test signatures.

Use Toolchains, the chat package installer, or `pkg install -y openjdk-17 make` in Terminal. The installer uses authenticated Termux packages and verifies javac. The first installation requires network and storage. Reopen an existing terminal after installation through another screen. Android SDK components are separate. Package availability depends on architecture and repository support. Private projects are the terminal working tree. For a document tree, use the file tools since Bash has a separate working directory.

The expandable file list shows successful changes from direct file tools, applied plans and private project commands. Tapping a current path opens it in the editor. Direct deletes use Trash. Shell operations can permanently remove files. Command scans compare metadata, skip dependency and build caches, and report incomplete scans beyond 20,000 entries. Large histories use SQLite activity pages with cascading deletion.

New Project → Continue in AstraCode chat, Build, Debug and ordinary messages use AiChatScreen. Plan requests and progress stay in chat. The separate review and settings screen has no conversation picker or second composer.

The offline catalog manages links to verified executables shipped with the app. Use Toolchains or `pkg list-all`, `pkg install NAME` and `pkg uninstall NAME`. A system fallback may still exist. This is a local catalog, not the upstream apt repository. External toolchains are disabled by default. Compatible snippet and skill packs use the in-app extension shelf.


Chat accepts general questions and retains thread history. The provider and model buttons open separate selections. Search jumps to a message, the menu shows recorded activity, and the overflow menu opens connections, planning and new chats. Public summaries, action results and changed files expand separately. The code viewer uses the editor highlighter.

Tools controls which actions the model may request. Chat returns redacted result excerpts automatically. Each model gets up to twelve calls per turn. The CLI bridge has its own permissions. Search depends on DuckDuckGo availability.

## Android chat and terminal details

- Home, team requests and plan drafts use the same conversation screen. Workspace plans have separate review and model settings. The transcript renders Markdown as it arrives and targets 600 to 1,440 characters per second as queued text grows, capped at 32 per frame. Saved turns report input and output token counts, with a tilde on text estimates when exact usage is unavailable.
- The composer shows the project’s current access level. Moderate asks before each tool action. Full Access enables all available tools and approves changes automatically. Custom automatically approves selected groups and asks about other enabled tools. A plan applies as one transaction only when all its changes are authorized. Existing conflict checks still run. Commands and installation scripts can access the network and change any file available to the app.
- Workspace planning accepts up to 60 source files totaling 25 MiB. Chat API text attachments share a 25 MiB budget. Provider context limits still apply. CLI prompts and teams containing a CLI use 26,000 bytes of excerpts. Gemini Files can receive media streams and PDFs. Other supported vision routes use up to 3 MiB of images inline. Media is excluded from local chat history.
- Opening Terminal initializes the interactive PTY and private home inside the app. The terminal libraries come from termux/termux-app v0.118.3, revision 5b657c6adf4304e5198951ce815fe0205dcac29c. The Gradle module adapts descriptor ownership to Android ParcelFileDescriptor. A first build needs Git, curl, readelf, Python 3, the NDK and network access. termux-core/bootstrap.py verifies Termux bootstrap 2026.02.12-r1+apt.android-7 checksums and bundles Bash and supporting binaries for all four ABIs. Sources and package recipes are at https://github.com/termux/termux-packages. APK assets include upstream package notices. The optional external Termux bridge still handles its separate pkg tools, vendor CLIs and SDK builds.

## Release signing

CI uploads debug and preview. It checks release and standalone using local test copies that stay on the runner. The offline signing artifact contains the unsigned regular APK and Android signing library. Never install the unsigned input. Use the same private AstraCode release key for every update to com.astracode and increase versionCode. The certificate SHA-256 fingerprint is `603A3F9AF8BD2AC924180E26709953E4438ECF781D289866D78264B230B6F3FA`. Earlier CI installations signed by a different key require a backup and clean install.

For repeatable local releases, supply a private keystore outside the checkout using `ASTRA_SIGNING_FILE`, `ASTRA_KEY_ALIAS`, `ASTRA_STORE_PASSWORD` and `ASTRA_KEY_PASSWORD` through your local environment. Run `./gradlew :app:assembleRelease :app:assembleStandalone`. Keep the key and its backup private. Without the file setting, these local builds remain unsigned.

## Recovery on main

- In the workspace planner, turn on Split work across agents and Save progress under Team. The last saved run per workspace can reopen under Task. The app asks before continuing pending tasks. Completed proposals can be reopened locally. Applying or discarding a proposal clears the matching copy. Forget leaves the conversation intact. Deleting the source message removes its saved run.
- Chat → History → Recover drafts saves unsent text for this workspace after a short delay. Turning it off clears stored drafts for the workspace. Blank, oversized and detected secret-bearing drafts are excluded.
- Both options start off. Recovery uses Android Keystore and a separate encrypted table in the conversation database. Entries expire after seven days and are pruned on access. Limits are eight runs of 768 KiB and 24 drafts of 64 KiB across the app. Recovery does not encrypt existing chat history. Keep a separate backup of important work.
- Regression coverage includes conversation database migration, partial failure, cancelled workers, offline review, changed inputs, draft isolation, encrypted reopen and deletion. Check the current revision’s Actions results for test outcomes.

## Feature coverage and boundaries

| Workflow | Code and entry point | What still needs work |
|---|---|---|
| Model selection and accounts | `ChatModels.kt` stores per-thread routing. In Models, search by provider, CLI command or a last-used model ID. OpenAI, Gemini, Anthropic, OpenRouter, DeepSeek, Groq, Mistral, xAI, Cerebras, NVIDIA and custom HTTPS endpoints are API routes. `PhoneRuntime.kt` calls agy, Claude Code, Codex, OpenCode or DeepSeek Harness. | Exercise authenticated requests and quotas with real accounts. Antigravity switching uses CLI logout followed by login, one account at a time. |
| Teams and skills | Chat → Team runs two to four independent answers with up to three running at once. Agents → Plan a workspace change uses `AiAgentOrchestrator.kt` with API workers, task dependencies, scoped files, proposal merging and a review step. `AiTaskGate.kt` pauses new batches. | `AgentRuns.kt` keeps status and tool names for the last eight runs. With Save progress on, Task → Resume revalidates files, editor drafts, settings and destinations before retrying only unfinished workers. Test interruptions with real providers and large workspaces. CLI answers cannot directly modify the private workspace. |
| Local development | Build → Toolchains connects Termux. In Build or the Gradle task panel, select an entry under Problems to open the file, line and column. Kotlin, Java, C/C++, Dart, TypeScript and Android XML locations are recognized in supported formats. Install Python and the selected toolchain. `PhoneBuild.kt` transfers saved files, skips recovery and common secret files, and validates a returned debug APK or bundle. `BuildHistory.kt` keeps up to twelve outcomes and the most recent successful binary while cached. | Verify Flutter, SDK and native binaries on the target architecture. Package availability depends on enabled repositories. Build cancellation and optional notifications are tied to the running app. Develop includes mission recovery and a foreground notification. Release signing is available separately. |
| Plugins and preview | `DeveloperExtensions.kt` reads snippet contributions from compatible VSIX files and instructions from Markdown or ZIP skills. Chat’s attachment menu can override shared skills per project. Built-in snippet packs include Kotlin, web, Python, C/C++ and Dart. `ExtensionHost.kt` manages compatible extensions in code-server on a separate Termux copy. `WorkspacePreview.kt` handles saved static sites. | Review edits brings one existing, unchanged UTF-8 file up to 32 KiB back to the editor after approval. New and deleted files, bulk sync and merge conflicts still need manual handling. Test specific extensions and runtimes on a phone. General desktop extension compatibility, signed updates, rollback and a full MCP host remain open. |
| Source control | `WorkspaceGit.kt` supports private local repositories, diffs, staging, commit and recent history. `WorkspaceHub.kt` provides GitHub browsing. `SourceControl.kt` launches SSH and SFTP in Termux. | Integrated push, pull, merge conflict resolution, GitHub mutations, remote agent sessions and automatic transfer reconciliation remain open. |
| Additional reference features | The app includes speech input, optional floating controls, appearance export and an isolated preview. | The reference app also covers on-device GPU inference, a bundled Linux desktop, device integrations, remote execution, widgets and richer voice and media workflows. These are outside the current implementation. |

## Implemented or substantially advanced

| Area | Recorded implementation | Remaining validation / gaps |
|---|---|---|
| App shell and UI | Mobile workspace redesign, navigation/drawer, three dark themes, boxless editor, draggable floating AI assistant, modal handling, appearance settings, folder sorting | Audit all screens for clutter, accessibility, keyboard and small-screen regressions; remove only demonstrably obsolete UI |
| Workspace/filesystem | Bounded binary/text reads, weighted LRU cache, safe move semantics, SAF verification, code-server workspace export | Verify complete project lifecycle, atomic writes, external change reconciliation, indexing and recovery |
| Editor | Piece Table edits and undo/redo, language-aware completion, configurable local LSP, completion/hover/navigation, references and rename protocol work | Verify large-file performance, formatting, refactoring UI, navigation with generated files, editor draft recovery and language coverage |
| Terminal | Managed process lifecycle, output limits, cleanup, Toybox-compatible launcher, Android API 26 smoke-test coverage added | Verify interactive shell behavior, process recreation, background tasks and runtime installation on real devices |
| Git | Local review and commits, Android 8 compatibility | Verify staging/unstaging, branch operations, remote authentication, push/pull and conflict resolution |
| GitHub | Read-only project browser | Verify repository authentication, pagination, PRs, issues, Actions logs/artifacts and releases |
| SSH | Connection profiles and target validation | Verify host-key handling, remote shell, transfer/sync, tunnels and reconnect |
| AI providers | Additional chat APIs, explicit agent routes, simplified provider/model selection | Check provider capabilities, streaming, fallback and credential handling with real accounts |
| AI chat | Native chat, rich text, per-thread model switching, isolated drafts with optional encrypted recovery, selected-file AI tools | Verify persistent conversation lifecycle, context budgets, secret filtering, attachments, usage and draft recovery across process death |
| AI agents | CLI account bridge, shared skills, API/CLI comparison, dependency scheduling, queue pause, review and run history | Verify cross-provider plan execution, recovery and partial checkpoints on real projects |
| Antigravity | Debian/Termux setup, installer flow, CLI model listing and quota UI | Verify actual supported CLI sign-in, account switching and isolation, model discovery, quota and execution on ARM64; do not assume unofficial authentication works |
| Plugins/skills | Bounded VSIX and skill importers, extensions UI, shared skills for CLI agents | Validate host installation, extension runtime compatibility, file return and removal on a real phone. Versioned updates, rollback and a broader catalog remain open. Importing VSIX is not full VS Code compatibility |
| Local builds | On-device transport, phone build profiles, React Native path, artifact discovery, build history and last-good artifact tracking | Validate real APK/AAB builds, Gradle/JDK/SDK/NDK and framework toolchains, cancellation, signing, install and low-memory behavior |
| Preview | Live preview redesign/workspace integration recorded | Verify supported frameworks, refresh, port handling, WebView isolation and diagnostics |
| Settings | Workspace appearance settings and validated display-only backup | Verify broader settings/profile export, restore, migration and exclusion of credentials |
| Reliability | ICU startup fix, Termux result handling, bounded output and secret redaction, pinned CI actions, UI and device regression tests added | Run CI and instrumentation; audit security/privacy, storage, recovery, notifications, performance and cross-feature integration |

## Remaining work — proposed priority order

### P0 — Establish a reliable baseline
- [ ] Inspect the full source tree against all 30 sections of Project.md; record exact files and test evidence for each requirement.
- [ ] Run the repository's existing CI checks, Gradle unit tests, lint, debug assembly, Python tests and Android instrumentation.
- [ ] Test on API 26 and a current ARM64 Android device; reproduce and fix crashes, ANRs, build failures and lifecycle regressions.
- [ ] Audit obsolete UI, dead code, dependencies and duplicate controls. Keep credential protection, permission boundaries and safe file operations even when removing security-related UI clutter.
- [ ] Confirm no regression in project opening, editing, terminal, Git, chat, preview or builds.

### P1 — Complete the mobile UX and AI workflow
- [ ] Review every screen, simplify hamburger navigation and provider/model switcher, and remove redundant labels without hiding errors or important approvals.
- [ ] Verify per-chat model switching preserves history, drafts, attachments and explicit routing.
- [ ] Complete provider capability inventory, secure multi-account management, connection validation and error handling; add useful missing providers through supported APIs.
- [ ] Verify Antigravity installation, login/logout, account switching, model selection and quotas using supported CLI mechanisms. Document device and service limitations.
- [ ] Complete AI context controls, patch preview, atomic application, conflict detection, undo and permissioned tools.
- [ ] Extend multi-agent comparison into coordinated planning, execution, review and testing with bounded concurrency, ownership of edits, task dependencies, cancellation and resumable checkpoints.

### P2 — Local development and extensibility
- [ ] Compare Antigem (https://github.com/antigem/antigem) feature by feature against AstraCode; maintain a parity matrix and independently designed improvements. The workflow matrix above covers major areas. Individual feature verification remains open.
- [ ] Verify end-to-end local build and artifact installation for Android, then supported Flutter, React Native, Node and native profiles; clearly distinguish local from remote execution.
- [ ] Finish runtime/toolchain discovery, dependency caching, build diagnostics, signing, artifact validation and recovery.
- [ ] Define plugin/skill compatibility and execution contracts; enable supported skills across AI routes, with permission checks and resource limits.
- [ ] Complete Git/GitHub/SSH workflows, preview and code-server interoperability.

### P3 — Full specification and future roadmap
- [ ] Close remaining Project.md gaps in workspace lifecycle, editor/LSP, settings, notifications/background execution, security/privacy, diagnostics, storage and resource management.
- [ ] Add learning/release information and cross-feature integration tests.
- [ ] Evaluate advanced debugging, database/API tools, collaboration/cloud workspaces, expanded language support, extension catalog, advanced AI automation and deployment workflows from Project.md §26.
- [ ] Publish verified release notes, supported-device/toolchain matrix and known limitations.

## Acceptance and handoff rules

- Do not mark a feature verified solely because a commit, UI button or test exists.
- Record implementation paths, test commands/results, device/API level and commit SHA.
- Use supported authentication; never expose tokens or bypass provider restrictions.
- Preserve user files, existing functionality and backward compatibility; avoid destructive migrations.
- Keep this file updated after each implementation batch. Move tasks to completed only with evidence, and record blockers and the next concrete action.
- Next, run the Kotlin starter through Build on a physical ARM64 phone and record SDK, JDK, Gradle and package versions along with the result.

## Recent implementation history

- [9a44b35](https://github.com/MrRedhood/AstraCode/commit/9a44b3501800f9a122ffa000fecb1998f485da5a) fixed cached artifact lookup on Android 8 and added queue pause, run records and code-server extension management.
- [bd2a3a4](https://github.com/MrRedhood/AstraCode/commit/bd2a3a448226dade9559b8cc872a98dbe1eb2892): Improve chat, mixed CLI teams, Antigravity setup, workspace appearance, file sorting and phone builds
- [5d2ce82](https://github.com/MrRedhood/AstraCode/commit/5d2ce82b786276335a8d8c1ec83b0b66f51a9c58): Support Git on Android 8, add code-server workspace exports and extend AI tools for selected files
- [0cb21c1](https://github.com/MrRedhood/AstraCode/commit/0cb21c1a47db2183b7014eac9dd06334f1cf0167): Add local Git review and commits, GitHub project browser, SSH profiles and phone diagnostics
- [bf12424](https://github.com/MrRedhood/AstraCode/commit/bf12424d813f41549eacfecc3891b19421d85edc): Fix Android ICU snippet startup crash and Termux result handling, validate SSH targets
- [d79e1f2](https://github.com/MrRedhood/AstraCode/commit/d79e1f20c569667b166489f798e4e038f0ef8c15): Switch chat models per thread, compare team replies and use local CLI accounts with shared skills
- [b1a887a](https://github.com/MrRedhood/AstraCode/commit/b1a887a62047e7aead23c8ddf0d58c4fd02c5077): Rework mobile workspace, navigation, editor, agent settings, extensions, local builds and live preview
- [e9bc1e8](https://github.com/MrRedhood/AstraCode/commit/e9bc1e8517d0f65721fb91e2d864b4d4819c8066): Add on-device build transport, CLI account bridge and bounded VSIX and skill importers
- [7bb36a4](https://github.com/MrRedhood/AstraCode/commit/7bb36a4acfc4f3bdc9138fa66dfeacf81dca5f2d): Support four more chat APIs and explicit agent routes, respect task limits and allow Project.md in CI
- [785452d](https://github.com/MrRedhood/AstraCode/commit/785452d499058b13d2fea6e5d25d9d693041a072): Add comprehensive AstraCode project specification
- [948e57f](https://github.com/MrRedhood/AstraCode/commit/948e57fb3a3e382a9f3edfb4c94a40a15a46323c): Wait for slash command UI status in test
- [b983c30](https://github.com/MrRedhood/AstraCode/commit/b983c30f46fbbd8d9cbcd0c75f2eae2f952bec2b): Improve AI chat controls and rich text rendering
- [2aa29bb](https://github.com/MrRedhood/AstraCode/commit/2aa29bb36c7ed69fce6df8344e360f9f378d1be0): Test floating AI assistant drag persistence
- [a3f3614](https://github.com/MrRedhood/AstraCode/commit/a3f3614b4b515ddaa9b56c4862164d5f04d97402): Correct stale editor UI test expectations
- [7109b56](https://github.com/MrRedhood/AstraCode/commit/7109b56bcea1f49dc74aa1eefbbfe966f3d85b75): Hide floating AI assistant behind all modal surfaces
- [8bb9106](https://github.com/MrRedhood/AstraCode/commit/8bb910641b45f2befd4d46793c3a17c10ebc2762): Fix Compose UI test absence assertions
- [e825dab](https://github.com/MrRedhood/AstraCode/commit/e825dab3c01c5f90914b530b039370ae1fbe5f69): Keep floating AI button clear of modal screens
- [a568e24](https://github.com/MrRedhood/AstraCode/commit/a568e24b04b960dfccd63fe4e83e83c328c2c985): Remove legacy AI controls from the editor drawer
- [8ddec54](https://github.com/MrRedhood/AstraCode/commit/8ddec5492cbea728473b7ac4f49d426b5bbdd1b7): Remove unused saveable-state import
- [4d0b0e0](https://github.com/MrRedhood/AstraCode/commit/4d0b0e0fa09090e31ddac3578f8edc75908146fa): Persist floating assistant position without saveable state
- [e25b726](https://github.com/MrRedhood/AstraCode/commit/e25b72645e05efa7f1c5ad6725955b4817abc584): Clarify the AI control center entry
- [95fb383](https://github.com/MrRedhood/AstraCode/commit/95fb383057a83ff9b1806fe955557662debd8b82): Fix Compose imports for floating AI assistant
- [0adc903](https://github.com/MrRedhood/AstraCode/commit/0adc903aca7e1a9dcd3b5e647f991d2f7df5504f): Test floating AI launch and refine drag interaction
- [72f70ff](https://github.com/MrRedhood/AstraCode/commit/72f70ff84189ae9b99002be6f900789e02daaa71): Simplify provider and model selection in AI chat
- [801ab6d](https://github.com/MrRedhood/AstraCode/commit/801ab6d43ffa9dc8e213ab20b9e590f31498c347): Move AI access into a draggable floating assistant
- [079da9a](https://github.com/MrRedhood/AstraCode/commit/079da9aa49376d894a19e35f38a209bdcf400a59): Polish the full-screen boxless code editor
- [655b1d3](https://github.com/MrRedhood/AstraCode/commit/655b1d3b208bf4efe321c5d7d1080c49928d6ac9): Fix Compose UI test API imports
- [bf9b1e0](https://github.com/MrRedhood/AstraCode/commit/bf9b1e08e21e8cc33e90bd1fcbb9a2514074a9db): Fix theme-aware workspace drawer compilation
- [325392c](https://github.com/MrRedhood/AstraCode/commit/325392c9064c1b2972ed37519787460ef16e8fe1): Build native AI chat interface and monochrome theme
- [bd194f5](https://github.com/MrRedhood/AstraCode/commit/bd194f58fe0e71c000b90a99a9a7052b58b5cab6): Remove duplicated terminal runner closing brace
- [292a1eb](https://github.com/MrRedhood/AstraCode/commit/292a1eba0ab43a784ae8454d3d2f64e821233d5e): Fix terminal supervisor script construction

## Autonomous Development 2.0 roadmap

Commit `6a156fd` grouped redacted chat context into recent messages, related excerpts, explicit user decisions and a bounded extractive digest; edited, deleted and retried rows do not persist in the prompt cache. This batch adds a robot quick-actions dialog and stops interpreting free-text status labels as success events. In both cases, use the exact commit’s Actions results for verification. Persistent project memory and a physical ARM64 build/install/launch are still open.
The current chat inspector reports the redacted earlier-message context prepared for a completed reply. It excludes raw current prompts, attachments and tool results and is not a wire capture.
AstraBot’s workspace-specific accent can be chosen from four presets without changing the app theme or the distinct error and skill colors.

### Implementation and verification ledger

This ledger follows the 60-feature roadmap and its shared systems. Partial means related code exists but a required capability or its end-to-end integration is missing or unverified. Open means no equivalent workflow was confirmed. A successful build is not proof of a physical Android workflow.

| # | Item | Status | Evidence and limits |
|---:|---|---|---|
| 1 | Interactive AstraBot | Implemented | Chat robot opens current model, tools and permissions, validated by Android CI on 8114674. |
| 2 | Emotion engine | Implemented | AstraBot reacts to typed admitted tool execution and actual results, local browse/edit/chat and idle signals, genuine team and build work, and permission waiting. Captions/model text cannot trigger celebration; successful build or completed evidenced Mission remains required. |
| 3 | Voice conversations | Implemented | Chat → AstraBot actions → Start voice conversation enables session-scoped spoken replies with the installed offline TTS voice. Dictate via Android recognizer, review/edit and explicitly Send; only newly completed replies in the armed visible conversation are read aloud, recognized secrets/code omitted, stop on hide/switch/end. Recognition follows Android provider availability/preferences; no continuous microphone or automatic send. |
| 4 | Floating AstraBot | Implemented | The character shares workspace accent and idle sequences with chat, supports clamped long-press drag, restores its position across recreation, and exposes accessible move and reset actions. |
| 5 | Robot customization | Implemented | Workspace accent, explicit accessories, and editable expression sequences persist across chat, floating and mini-editor AstraBot. No arbitrary drawing or script execution. |
| 6 | Robot-to-agent interaction | Implemented | Chat shows typed team handoffs. Develop's task dependency panel visualizes actual source→dependent proposal validation with AstraBot expressions and live stage changes; no arbitrary messaging or fabricated build status. |
| 7 | Mini robot mode | Implemented | An opt-in workspace editor setting docks a compact animated AstraBot, shows local editing and active work states, respects reduced motion, and opens the real chat without a provider requirement. |
| 8 | Achievement animations | Implemented | AstraBot badges follow explicit successful Gradle results and completed Mission checks, including bug-fix goals. Failed, cancelled, partial, and unverified outcomes cannot trigger celebration. |
| 9 | Smart suggestions | Implemented | Offline context-sensitive shortcuts review the last failed action, draft a non-mutating review of the active file, or open workspace tasks; never runs a tool or sends a message. |
| 10 | Robot Animation Studio | Implemented | Local pose gallery and idle sequence editor create, reorder, time, preview and persist animations from a safe pose library. Overrides neither verified execution states nor reduced motion. No raw animation scripting. |
| 11 | Autonomous goal engine | Partial | MissionPanel.kt, MissionRunner.kt scope missions and verify selected outcomes; live phone/provider runs remain unverified. |
| 12 | AI task dependency graph | Implemented | Actual Mission assignments retain prerequisite numbers, wave, and safe per-worker checkpoint status. Develop → Mission → Show task dependencies displays queued, ready or validated work. Cycles and invalid prerequisites are rejected. |
| 13 | Self-correction engine | Implemented | Mission classifies observed failed operations and selects existing one-time dependency-cache recovery, bounded source/test/acceptance replan with full re-verification, or safe pause for environment, unavailable/invalid review, missing evidence, unknown results and exhausted budgets. Records a distinct recovery reason. No arbitrary automatic edits after infrastructure/unknown failures; user can resume after resolving them. |
| 14 | AI confidence estimation | Implemented | Chat distinguishes recorded change outcomes from unverified tests. Mission reports evidence coverage from actual build, test/report, APK/AAB and matching-device checks, and names missing evidence. Qualitative confidence, never a probability of correctness. |
| 15 | Autonomous test generation | Partial | Mission requests regression coverage. Analyze’s Focused test generation can propose a new unit, Android integration or UI Kotlin test against one approved source; paths and stale source are verified, previewed writes are not auto-run. After saving, separately review/run the configured test command; a fresh exact generated local class report proves passing tests, not an exit code alone. Device/provider verification remains. |
| 16 | Smart context compression | Implemented | Bounded recent and extractive context; separately opt-in archive keeps up to 12 short older user excerpts, favors explicit cues, redacts recognized secrets, skips long messages and code blocks, and erases on opt-out. No semantic or full-transcript retention. |
| 17 | Long-term project knowledge | Partial | Encrypted workspace decisions and an explicit local architecture metadata index survive restarts. The offline refresh now records bounded, recognized direct Gradle dependency coordinates and scan coverage, excluding catalogs, transitives and unsafe paths. Sharing each layer remains separately opt-in; code/semantic index, automatic decisions and richer architecture remain open. |
| 18 | Multi-model consensus | Implemented | Chat team comparison plus opt-in autonomous mission paired review: two explicitly approved distinct configured API routes receive the same complete bounded supported-source diff and recorded checks; both strict decisions must accept before verified completion. Model routes can share underlying weights; no statistical calibration or live provider claims. |
| 19 | Automatic agent specialization | Implemented | Missions create temporary scoped specialists for assigned source types (tests, build, UI, docs or general). Only currently approved matching workers are eligible. Mixed scopes use an approved general worker if available, otherwise the selected workspace route. No permission or file scope is expanded. |
| 20 | Autonomous task resumption | Partial | Verified Mission checkpoints preserve dependency waves and validated workers within an interrupted parallel wave. No source writes until every assignment validates; interrupted commits require review. Live provider/device restart coverage remains. |
| 21 | Interactive tool timeline | Implemented | Chat’s Live actions and saved Actions expose individually expandable commands, file operations and skill executions, with recorded label/outcome, timing, safe file links and policy decisions. Raw command output remains private rather than stored in the timeline. |
| 22 | Live code diff streaming | Implemented | Chat streams proposed diff/patch fences visibly and live Actions now shows bounded redacted actual text mutations after successful dedicated create/write/replace, distinguishing saved-file writes from unsaved editor-buffer edits; expand action and open recorded file. Raw diffs remain ephemeral (not persisted or sent to provider). Terminal/other tool edits and historical raw diffs are not inferred. |
| 23 | Chat checkpoints | Implemented | Explicit paired chat-and-source snapshot in private projects. Review each changed source path and optional Recovery moves. Restore through a checked transaction; a durable pairing journal can finish a verified branch after app shutdown. The original chat remains unchanged. |
| 24 | Branching conversations | Implemented | Local chat message menu forks the selected prefix transactionally in the same workspace; keeps origin metadata and avoids replaying actions or charging duplicate usage. Project files are unchanged. |
| 25 | Multi-Model Chat Rooms | Implemented | Chat → Compare answers can explicitly remember a 2–4 configured API-model team per conversation. Reopen restores only exact current configured routes/roles/endpoints; changed or missing members require review and never silently substitute. Real independent replies share the room's conversation context; optional separately reviewed consensus. Use one model or change route to clear membership; deletion clears roster. Each explicit Send may incur multiple model charges. |
| 26 | AI response comparison | Implemented | Chat comparison opens independent saved replies and complete proposed diffs side by side. For two single, unredacted, bounded Git text diffs, private clean local HEAD and user-reviewed trusted test command, optionally run a baseline and each patch in separate fresh detached worktrees, validate paths and actual Git apply, isolate original tree and record observed exit outcomes only. Exact base/patch/test digests and paired timestamps persist with the owning comparison and erase with it. Different runs are labeled, no original patch apply, no model test claims, no OS sandbox, no unsupported/binary/oversized patches. |
| 27 | Chat-to-task conversion | Implemented | Save as project task persists redacted message text per workspace; list, toggle completion, remove, or add to a draft. Nothing executes automatically. |
| 28 | Intelligent error cards | Implemented | BuildProblems provides bounded source-linked diagnostics and expandable local suggested checks for known error categories. Failed Chat requests show matching safe provider/network checks. PackageInspector imports/pastes stack traces, shows matching known workspace frame links with ambiguity preserved and local classified suggestions, and can draft a repair for review. Unknown formats remain unsupported; no automatic fixes. |
| 29 | Context inspector | Implemented | Chat → AstraBot → Inspect chat context shows the exact bounded initial prepared recent/older conversation and project decisions/corrections/architecture layers, follow-up excerpts, plan state and actual prepared attachment references/character counts plus selected skills whose instructions or catalog entries were included. Historical receipt is redacted, opt-in and scoped; erase on disable. Raw attachment/skill/tool bodies, private reasoning and provider transport formatting are deliberately excluded; Actions shows subsequent tool activity. |
| 30 | Token and cost dashboard | Implemented | Workspace Resources & usage distinguishes assistant-entry estimates from per-request provider/model/agent attempts (including interrupted attempts with reported usage) and priced subsets without double-counting. Development API/CLI accounting saves attempts plus returned/failed/interrupted outcomes, separate approximate text and provider-reported input/output/cache metrics and estimated cost when provider metadata exists. Old records decode, unknown/CLI billing remains unknown, synthetic usage-only failure notices are kept in transcript but excluded from retry/model history. No prompt/media billing claim or actual invoice total. |
| 31 | Project-wide symbol index | Partial | ProjectLens.kt indexes bounded sources and navigates exact saved Java/Kotlin/JS/TS token occurrences, distinguishing imports and known declarations; no scope-resolved indexing. |
| 32 | Intelligent code completion | Partial | CodeCompletion.kt provides editor suggestions; no full language-server parity. |
| 33 | Real-time error detection | Partial | Opt-in offline JSON/XML syntax diagnostics update while editing and navigate to the exact first issue. BuildProblems shows compiler output separately; no general LSP or real-time Kotlin compiler. |
| 34 | Split editor | Implemented | Wide project editors can edit an existing second tab’s live independent buffer beside the primary, with split save and the existing workspace autosave. The side pane is a bounded plain-text editor; promote it for full editor tools. Narrow-window support remains out. |
| 35 | Code minimap | Implemented | Interactive wide-editor minimap with an opt-in phone setting, tap/drag navigation, accessible line selection and tracking for bounded text files. |
| 36 | Visual Git history | Implemented | Offline local commit graph shows bounded HEAD and existing branch topology, real parent edges and selected commit changes against each parent. Does not fetch or mutate refs. |
| 37 | Dependency conflict resolver | Partial | Project health can preview safe multi-script alignment for conflicting direct literal Gradle dependencies, with manual fixed version and reviewed source apply. Catalogs, transitive solver and compatibility proof remain open. |
| 38 | Automatic project migration | Partial | Project health previews direct literal Android compile/target SDK upgrades in the selected Gradle script, preserving min SDK and rejecting dynamic/ambiguous/downgrade declarations; existing reviewed source transaction applies them. No general Kotlin, Gradle plugin or framework compatibility migration. |
| 39 | Integrated performance profiler | Partial | The authorized ADB benchmark captures measured memory, CPU, frames and successful launch duration. Local comparisons and explicitly pinned encrypted baselines are isolated by device and app; no streaming tracing or physical device verification. |
| 40 | Visual debugger | Partial | DeviceInspection.kt and TestBench.kt inspect output; breakpoint/step/locals integration unverified. |
| 41 | Agent supervisor | Partial | DevelopmentRun.kt and MissionRunner.kt coordinate tasks and limits; not isolated supervision. |
| 42 | Agent resource manager | Partial | Mission command/token/time limits and dependency waves; chat comparisons enforce a per-workspace concurrency cap and throttle to one request during Battery Saver or low memory. No system-wide CPU reservation or provider cost quota. |
| 43 | Agent communication bus | Partial | AgentRuns.kt and MissionRunner.kt pass dependency outputs; no general bus. |
| 44 | Agent capability registry | Implemented | Local agent recipes show actual enabled, approval-gated and disabled tools and resolve chosen skill references against the workspace’s installed, selected skills. The executor enforces the same skill scope; unrelated provider-native abilities are not assumed. |
| 45 | Agent recovery manager | Partial | Resumed Missions keep individually validated worker proposals and retry only unfinished workers in the current wave. Android fixtures exercise interruption and real local build/test commands; no independent remote or external CLI recovery. |
| 46 | Agent evaluation engine | Implemented | Workflow steps distinguish actual executed tool evidence, optional required literal output, optional independent trusted local verification command (fresh approval, existing permission/budget, private output, actual exit 0), and optional separate AI review. Failed/unverified/declined required checks block dependent work. Encrypted latest scoped step evidence records outcomes and verifier fingerprint, no raw command result or invented test count; dry-run reflects verification prerequisites. |
| 47 | Agent versioning | Implemented | Local Agent editor keeps five prior revisions, compares steps, and restores through a new revision that does not inherit approval. Built-ins remain read-only. |
| 48 | Agent workflow templates | Implemented | The workflow editor loads reusable local, editable development/test and source review presets with real built-in agents, explicit dependencies and per-step confirmation. Loading a template performs no commands or model calls. |
| 49 | Agent execution isolation | Partial | Mission proposals stage in separate agent-owned directories with validated write scopes. Parallel chat comparisons are read-only even under full access. External Termux CLI and build execution are not OS-sandboxed per worker. |
| 50 | Agent activity dashboard | Partial | Current workspace Agents → Timeline joins actual chat comparison handoffs, development Mission state and run/approval/test outcomes of local workflows without replaying tools. In-memory dashboard is not cross-workspace or a CLI/remote activity monitor. |
| 51 | AI app factory | Partial | New private workspaces can generate two reusable offline products (notes and checklist) with persistent native activities, distinct application IDs and wrapper. Existing missions can customize them; no bulk coordinated production pipeline. |
| 52 | Screenshot-to-app engine | Partial | VisualStudio.kt and PreviewJourney.kt provide device/visual checks; screenshot-to-source fidelity unverified. |
| 53 | Voice-to-app development | Implemented | Develop can take an Android recognition result, review/edit it, fill the mission draft only on approval and start through normal mission permissions. Physical microphone and installed voice-provider availability are device-dependent. |
| 54 | Autonomous bug hunter | Partial | ProjectChecks.kt and ProjectAutomation.kt cover bounded defensive checks; no continuous verified proposed-fix service. |
| 55 | AI plugin generator | Implemented | Develop → Agents → Plugin packages offers offline SDK example and optional explicitly reviewed API generation of a real declarative AstraCode plugin package from a natural-language requirement. Strict validated typed tool manifest/dependency structure, preview and separate disabled install; no project source/skills attached to generation, no executable binaries/shell/plugin auto-enable. Supported custom tools execute through existing scoped approvals. |
| 56 | Visual workflow automation | Partial | The agent workflow editor provides a visual dependency graph with clickable steps and editable prerequisites, plus editable local presets. It uses the real manual-start workflow and existing approval controls; no general event or scheduled trigger graph. |
| 57 | Local environment manager | Partial | BuildProfiles.kt, PhoneRuntime.kt and optional configured workers; no per-project environment isolation proof. |
| 58 | Smart build accelerator | Partial | Build history and input baselines exist; no verified reusable artifact cache for arbitrary projects. |
| 59 | Autonomous release assistant | Partial | ReleaseDesk.kt and ReleaseProject.kt provide guarded signing/validation. BuiltAppPreview checks visible installed version and signer before updating. The reviewed preview APK can export package/version, exact checksum, visible installed compatibility and candidate signing certificate fingerprints. Full automated release handoff remains open. |
| 60 | AI project health monitor | Partial | Project build/test/lint evidence compares equivalent checks. Workbench’s optional daily local maintenance scan and manual scans track source-level counts in an encrypted trend. No background build scheduler or unattended repairs. |
| — | AstraCore | Partial | Chat, workflows and development tools share explicit grants and now retain typed blocked/declined/invalid records without raw arguments. Other provider/native adapters and full universal audit still remain. |
| — | AstraForge | Partial | Supported missions scaffold and verify local targets, then can preview or export checksum-verified Android artifacts. Physical-phone and authorized remote end-to-end checks remain open. |
| — | AstraLab | Partial | Unit/test reports and guarded ADB journeys verify APK bytes and real launch/labels. Visual Studio stores an explicit private local screenshot baseline, checks decoded size and sampled pixel changes against a tolerance offline. Live ADB baseline pipelines and physical handset checks remain. |
| — | Hierarchical AI Memory | Partial | Recent and extractive older conversation, related excerpts, encrypted user decisions and explicit local architecture metadata index. No automatic raw-code ingest or background semantic indexing. |

Verify each batch against the exact commit's CI and list limitations in this file. Do not treat a debug APK as a signed-update replacement without package, version and certificate checks.

Mission workers no longer receive source diffs for unrelated earlier assignments. Staging validates ownership and UTF-8 byte limits before proposals enter the coordinator’s checkpoint.

Chat branches copy an earlier transcript prefix into a new conversation, leaving the source and project files intact. Copied messages carry no tool history, commands, or duplicate usage charges. This is not a project checkpoint restore.

The chat task shelf stores redacted, bounded text per workspace, independent of conversation branching. Drafting a task does not send it or start a mission.

AstraBot’s avatar, local animation, accent settings, quick actions, and saved workspace tasks do not require a model API. Model-powered requests still need a configured supported provider or local CLI. Agent versioning rejects stale writes and resets routine approval after edits and restores. Android 8 Mission fixtures now match current assignment role headers before returning deterministic proposals.

Project decisions are stored in the existing project-scoped encrypted records. Relevant excerpts are added to initial prompts only when the user opts in for that workspace. The chat context inspector lists those excerpts without exposing attachments or raw tool results.

AstraBot now uses offline coarse UI events for browsing, editor activity, and composing. It returns to blinking after a brief local inactivity period; actual AI, build and terminal work have priority. No activity signal is sent to a provider.

Agent capability cards use the same compound project grants as ToolSession; for example, unattended skill import still needs both web and library grants. No new tools or permission defaults are enabled.

Built-app preview now checks the selected APK’s public signing certificate and version code against any visible installed copy, rechecks before opening Android’s installer, and avoids uninstall recommendations. Compatibility does not prove installation or a physical-phone build.

The optional, explicitly requested AstraBot expression pack adds 44 offline emotional, idle, action and tool poses. Idle gestures are spaced out; no idle or tap state indicates success. Studio previews are explicitly labeled simulations and never run models or tools. Live celebrations use recorded successful results.

### Offline AstraBot UI Designer and workflow foundations

Open AstraBot actions → AstraBot UI Designer, or Settings → Workspace controls. The designer supports four independent screen designs: editor shortcut buttons, Explorer’s Create menu, terminal tabs, and Chat’s menu. Long-press the handles to reorder controls, or use the accessible Up/Down controls. Relabel approved controls, show or hide optional shortcuts, adjust bounded text zoom, spacing and accent, then preview and apply. Essential actions retain their IDs and remain visible. Undo restores the previous applied design; Reset preview restores defaults after Apply. The local request parser supports named actions, zoom, density, and high contrast. Imported JSON uses the same validation. There is no API, network call, source-code rewriting, new arbitrary app behavior or removal of underlying functionality.

Workspace controls store toolbar Tab indentation, Explorer default sort and dotfile visibility, interactive terminal font/scrollback/quick keys, chat reply token labels, and idle gestures. Terminal scrollback applies to a new session; existing session state is kept. UI zoom does not shrink touch targets or reduce Android’s larger-font accessibility setting.

Mission evidence now rechecks the installed standalone APK hash on the authorized test device before launching it. A completed mission can explicitly open its checksum-verified APK in the normal Android preview flow, and artifact export stages verified bytes before opening the chosen destination. Device policies can prevent reading an installed APK for verification; such runs do not count as verified. Physical ARM64 build/install/launch still requires real-device testing.

The original 60-item ledger records four implemented items and 56 partial items (including the bounded generator scaffold). The four implemented items passed their integrated baseline on `8114674`; later changes use their own exact-revision workflows. All four shared system rows remain partial.

Project health history compares recorded outcomes against runs using the same configured checks; stores bounded encrypted counts/hashes/pass-fail only, no raw commands/logs. The offline designer can add hidden-by-default shortcuts for already-existing Save file, Open device file, Saved documents, and New chat actions without removing features or changing defaults. Older designs are migrated safely.

Extensions → Generate snippet plugin creates real .code-snippets packages from supported templates. Preview, export and install locally; packs remain disabled until the user explicitly enables them and inserts a snippet. Optional model proposals can select only a known template, a bounded title and a plain prefix. They cannot supply a body, plugins with executable code, network hooks or permission requests. Copying a proposal prompt does not send it.

Agent workflow editing can now load guarded read-only templates and reorder independent steps while preserving prerequisite links, numbering and approval choices. Removing a prerequisite is refused until dependents are removed. Loading or editing a workflow does not execute it.

## Using the current 0.13 roadmap slices

- In Chat, tap AstraBot for tools, project tasks, decisions, architecture memory, older chat memory, and the source checkpoint. In **Animation studio**, preview poses or assemble an **Idle sequence** and choose **Use idle sequence**. **Customize AstraBot** sets its accent and accessories. In compact editor mode, **Settings → Editor → Mini AstraBot in editor** docks it in the editor. Long-press the floating character to move it; TalkBack actions also offer explicit move and reset. Active tool/build evidence and reduced motion take precedence.
- The assistant reply menu offers **Branch from here** and **Save as project task**. **Chat and source checkpoint** stores an explicit local saved-text snapshot together with the current conversation point. Review changed paths and optional Recovery moves; per-file diff excerpts are bounded. Original chat remains, a new conversation branch opens only after the reviewed source state is confirmed, and an interrupted pairing offers finish/discard without silently editing again.
- In **Settings → Editor**, enable phone minimap or local JSON/XML syntax checks, use the minimap to jump by tap, drag or TalkBack, and tap the first diagnostic's line number to navigate. Kotlin compiler problems remain in the existing build report.
- In **Source control → Git → Commit graph**, select a commit and inspect its changed paths. Merge commits allow choosing a parent. The graph reads only local history and changes no refs.
- In **Develop**, **Dictate mission goal** uses the Android recognizer and gives you an editable review; select **Use as mission draft**, then explicitly choose **Start mission**. Recognition is device-dependent. Mission evidence distinguishes real exit status, fresh unit reports, debug artifact digests and authorized device launch/journey results.
- In **Visual Studio**, select the target and current images, save a private **Offline screenshot regression** baseline, and choose a sample-change tolerance. No provider is needed for that comparison. In **Project health & dependencies**, **Refresh architecture memory** saves metadata offline; Chat sharing is independently optional and off by default.
- **New workspace** includes Offline Notes and Offline Tasks reusable native starters. **Agents → Performance** can pin a local device/app baseline after authorized measurement. Model comparisons are read-only for AstraCode tools; optional consensus shows exactly which reply excerpts would be sent, and a separate approval is needed.

### Defensive storage and tool review

- SAF cross-folder moves keep the destination on incomplete source removal. Reverification compares both file trees and contents first, and refuses to remove source trees containing uncopied recovery items. Providers still supply no atomic compare-and-set.
- SAF saves verify the backup and recheck the live URI, metadata and bytes before attempting a write. A known concurrent edit is never overwritten; failed revalidation keeps a verified recovery copy. Writes after that recheck remain provider-dependent.
- Mirrors reject overlapping paths and type-changing replacements instead of deleting directories first. Extra destination data is pruned only after copies succeed and all candidates are checked for protected recovery data.
- Private device inspect commands use a distinct executor. The local result is available to the feature, but terminal/activity logs see only generic purpose and outcome, including on errors.

- In **Workbench → Project map**, scan the current project, pick a symbol and tap **References**. Tap an occurrence to open its source line. Results are lexical suggestions, not compiler-resolved references.
- In **Preview built app**, select a signed standalone APK and tap **Export APK review** to save a local integrity and update-compatibility report before installing. Android still makes the final install decision.
- In **Chat → AstraBot actions → Inspect chat context**, review memory prepared for the most recent completed turn by layer. This is not a saved provider transcript and avoids showing raw file and tool contents.
- In **Visual Studio → New Android layout**, rotation keeps the editing state, and **Save draft** / **Restore draft** retain a private project-specific draft across navigation without touching XML. Restore asks before replacing a different open draft. **Save layout** still writes reviewed project XML.
- Phone build results now require readable, nonempty APK/AAB manifests and verified ZIP payload sizes and CRCs before entering the artifact cache. Compressed network input remains bounded, with a separate 512 MiB uncompressed validation limit. This is an integrity check, not a signature or trust decision.
- On a wide workspace editor (at least 900 dp), open two source tabs and choose **Open split reference**. The second source scrolls independently; use **Edit this file** to swap it into the real editor or **Close split** to leave both tabs unchanged.

- After a successful two-or-more-model team reply, open **AstraBot actions → Review model comparison**. Select responses or complete proposed patches; model claims about tests are not verified results.
- In **Chat**, use **Dictate** to enter a draft; send it yourself. Open the assistant reply’s **Message options → Read aloud offline** to hear prose using an installed local Android voice, or **Stop voice** to stop. Reading never sends the reply to an AI provider, and availability depends on the Android voice installation.

## AstraCode 0.13 usage and verification map

Status labels are summarized in this document’s feature ledger. This map explains the current supported route for each feature and where a requested capability is still partial.

1. **Interactive AstraBot** (Implemented): Chat → tap AstraBot to open quick actions; the avatar works offline.
2. **Emotion engine** (Implemented): Use Explorer, editor and Chat normally. Typed active read, edit, search, shell and team signals take precedence while work is underway; approved operations and verified outcomes govern the expressions.
3. **Voice conversations** (Partial): In Chat, Dictate inserts Android speech recognition into the draft. Send it, then open the assistant reply’s Message options → Read aloud offline. Requires an installed offline Android voice, with manual turns and no continuous session.
4. **Floating AstraBot** (Implemented): Long-press and drag the floating AstraBot. Accessibility actions move to corners or reset position.
5. **Robot customization** (Implemented): Chat → AstraBot → Customize AstraBot. Pick accent and an accessory; idle sequence editing is in Animation studio.
6. **Robot-to-agent interaction** (Implemented): In Chat, a comparison team shows actual provider handoff progress. In Develop → Mission → Show task dependencies, Worker handoffs displays source and dependent agents with animated actual prerequisite availability and validation; AstraBot distinguishes these proposal states from separate verified build evidence.
7. **Mini robot mode** (Implemented): Settings → Editor → Mini AstraBot in editor, then open a file and tap the small character to open Chat.
8. **Achievement animations** (Implemented): Successful Gradle commands and completed, evidenced Missions show AstraBot badges. Merely streaming or printing “success” cannot trigger them.
9. **Smart suggestions** (Implemented): Chat → AstraBot actions → Suggested next. It may open tool activity or Tasks, or fill a blank review draft without sending.
10. **Robot Animation Studio** (Implemented): Chat → AstraBot → Animation studio. Choose poses, use Idle sequence to order and time beats, preview, then Use idle sequence.
11. **Autonomous goal engine** (Partial): Develop → Mission. Enter a goal and acceptance criteria, choose a target and explicitly start. Review evidence and current device/provider availability.
12. **AI task dependency graph** (Implemented): Develop → Mission → Show task dependencies. Read each task's prerequisites, wave and validated checkpoint state.
13. **Self-correction engine** (Partial): Develop → Mission uses bounded retries, selected dependency refresh and source guards. Review the actual failure before retrying.
14. **AI confidence estimation** (Implemented): Chat → Actions shows recorded change outcomes without inventing verification. Develop → Mission → Verification evidence lists the actual scope and missing checks, not a probability of correctness.
15. **Autonomous test generation** (Partial): Analyze → Focused test generation may propose a new Kotlin test from one reviewed source. Preview and save it, then separately review the configured test command. For a local JUnit class, a refreshed exact class report can verify passing tests; other runners need their own evidence.
16. **Smart context compression** (Implemented): Chat → AstraBot → Older chat memory. Off by default; enable bounded excerpts explicitly. Turn off and erase to remove them.
17. **Long-term project knowledge** (Partial): Project health & dependencies → Refresh architecture memory. Chat → AstraBot → Project architecture memory or Project decisions to review and separately opt in to model sharing.
18. **Multi-model consensus** (Partial): Chat → compare a team with Offer a consensus review. Review the exact excerpts and recipient before approving a separate synthesis.
19. **Automatic agent specialization** (Implemented): Develop → Mission → Show task dependencies. See temporary specialist roles matched to assigned files. If you approved configured workers, routing uses the validated file category and never expands tool or file permissions.
20. **Autonomous task resumption** (Partial): Develop → Mission → Resume reattaches to verified work when source/settings have not changed. Interrupted commits require review.
21. **Interactive tool timeline** (Implemented): While Chat works, expand Live actions. After the turn, open the reply’s Actions. Inspect the individual command, file or skill’s recorded outcome, duration and available file link; blocked attempts show reasons.
22. **Live code diff streaming** (Partial): As Chat receives a model’s diff or patch fence, read the colored live proposed patch. The preview never writes files; inspect normal tool activity to confirm what was actually changed.
23. **Chat checkpoints** (Implemented): Chat → AstraBot → Chat and source checkpoint. Save a paired point, review affected paths and restore into a new chat branch with guarded source edits.
24. **Branching conversations** (Implemented): Chat message menu → Branch from here. The original chat remains and previous tools do not replay.
25. **Multi-model chat rooms** (Partial): Chat → Team/Compare answers. Use two to four independent model routes in one turn; no persistent freely conversing AI room.
26. **AI response comparison** (Partial): After Team/Compare answers produces at least two replies, choose AstraBot actions → Review model comparison. Compare independent responses or proposed diff blocks side by side. The comparison does not run tests or apply patches.
27. **Chat-to-task conversion** (Implemented): Chat message menu → Save as project task. Open AstraBot → Project tasks to reopen or draft a saved item.
28. **Intelligent error cards** (Implemented): Build and test exposes compiler problems, source jumps and expandable Suggested check guidance. Failed Chat requests show local guidance for recognized connection or permission errors. Analyze → APK & AAB inspector → Crash localization imports/pastes trace, locates candidate source frames and suggests checks without automatically modifying source.
29. **Context inspector** (Partial): Chat → AstraBot → Inspect chat context after a completed turn. See separate recent/older chat, project decisions and project architecture layers with attachment counts; not raw prompt/provider logs.
30. **Token and cost dashboard** (Partial): Project health & dependencies → Resources & usage. Read provider/model and saved comparison-agent costs where known; absent prices are not billed totals.
31. **Project-wide symbol index** (Partial): Workbench → Project map → Scan project and compatibility. Pick a symbol, open References, and tap a saved source match to jump. Java, Kotlin and JavaScript/TypeScript matches are lexical, not scope-resolved.
32. **Intelligent code completion** (Partial): Type in the editor; compatible source text and language rules yield local completion candidates. Tap a candidate to insert without changing unrelated ranges.
33. **Real-time error detection** (Partial): Settings → Editor → Local JSON and XML syntax checks. Tap the issue line to jump; compiler diagnostics appear separately after builds.
34. **Split editor** (Implemented): In a wide (900 dp or more) project editor with two open source tabs, choose Open split reference. Edit the second bounded text buffer directly, use Save split to write its own file, or Edit this file to promote it for full editor tools.
35. **Code minimap** (Implemented): Use the editor’s wide minimap, or enable Show minimap on phones in Settings. Tap, drag or adjust the accessible range to jump.
36. **Visual Git history** (Implemented): Source control → Git → Commit graph. Select local commits and compare a merge against each parent without fetching or editing refs.
37. **Dependency conflict resolver** (Partial): Project health & dependencies → enter a direct group:artifact plus a fixed replacement version → Preview mixed-version alignment. Inspect all proposed script changes, apply separately and run configured checks. This does not resolve catalogs or transitive dependencies.
38. **Automatic project migration** (Partial): Project health & dependencies → Android SDK migration → enter a Gradle script, New compile SDK and New target SDK → Preview Android SDK migration. Review source changes, apply explicitly, then rebuild and test. Develop → Migrate project also drafts broader goals; dynamic declarations and framework upgrades remain separate.
39. **Integrated performance profiler** (Partial): Test bench → Performance. Choose an authorized device and package, sample metrics, and optionally pin a local baseline for matching data.
40. **Visual debugger** (Partial): Device, Logcat & SQLite or the test bench provide safe inspections and stack evidence. General breakpoints, stepping and variable watches are not complete.
41. **Agent supervisor** (Partial): Develop → Mission shows phase, worker graph, limits, evidence and interruption recovery. Global cross-workspace supervision is incomplete.
42. **Agent resource manager** (Partial): Develop settings limit commands, tokens and time. Settings → parallel comparison requests limits team concurrency and Battery Saver reduces it.
43. **Agent communication bus** (Partial): Chat team handoffs and Mission prerequisites transmit actual results; progress and dependency edits show this. No generic send-anywhere bus.
44. **Agent capability registry** (Implemented): Open a local agent’s Tool capabilities. For skills, type the exact task input or inspect the recipe reference to see whether the skill is selected for this workspace. Enable it in Skills before running; provider-native tools are not implied.
45. **Agent recovery manager** (Partial): Reopen a paused Mission and review its saved worker state before resuming. Previously validated parallel workers are not replayed; only unfinished work is retried.
46. **Agent evaluation engine** (Partial): Agents → Workflow editor → set an optional Expected output phrase on an added step. Success requires the actual outcome and the exact phrase before dependent steps start. An optional model review is separate.
47. **Agent versioning** (Implemented): Agents → select a local agent and view its version history. Compare or restore an earlier verified definition; approval settings are rechecked.
48. **Agent workflow templates** (Implemented): Agents → Workflow editor → load Android test and debug build, Android release source review, Workspace inventory or Maintenance review. Inspect the real step actions, prerequisites and confirmations before running.
49. **Agent execution isolation** (Partial): Mission workers propose assigned files independently; model comparisons are read-only. External Termux tools are not isolated at OS level.
50. **Agent activity dashboard** (Partial): Agents → Timeline → Workspace agent activity shows the current project's model replies, workflow prerequisites and approvals, and development Mission assignments. External agents and other projects are not included.
51. **AI app factory** (Partial): New workspace → Offline Notes or Offline Tasks. Choose a reusable project and generate it locally, then customize/build through the normal flow.
52. **Screenshot-to-app engine** (Partial): Visual Studio → target image and current image. With explicit approval a vision model can draft source; offline baseline compares images without a model.
53. **Voice-to-app development** (Implemented): Develop → Dictate mission goal. Use your Android recognizer, review/edit the transcript, use it as the draft, then explicitly start the mission.
54. **Autonomous bug hunter** (Partial): Analyze or Project health → run a local maintenance check. Review findings and ask for defensive fixes; no continuous verified-fix service.
55. **AI plugin generator** (Partial): Extensions/Plugins → Generate testable editor snippets from safe templates. Preview/export/install the declarative snippet pack; no executable plugin generator.
56. **Visual workflow automation** (Partial): Agents → Workflow editor → Open workflow graph. Select a node and change which existing steps must pass first. Save the editable workflow and run manually through the usual approvals.
57. **Local environment manager** (Partial): Toolchains and Develop profiles select local runtimes and configured commands. Setup may need explicit network and package approval; no general reproducible environment solution.
58. **Smart build accelerator** (Partial): Build profiles, Gradle cache and reports reuse selected local dependencies and outputs. No complete content-addressed shared build cache.
59. **Autonomous release assistant** (Partial): Preview built app → select a signed APK → Export APK review. Release Desk also helps review manifest/version and draft a listing. Verify and approve packaging/signing separately; the report is not a signature trust verdict.
60. **AI project health monitor** (Partial): Project health & dependencies keeps actual build/test/lint outcomes. Workbench → Maintenance → Enable daily scan tracks source counts while the project is open and idle; open Source health trend to compare. No background build schedule or automatic repair.

### Major systems

- **AstraCore**: A common execution and review layer, used through Chat tools and supported Workbench and Develop actions. Inspect a completed action's structured execution or policy outcome. This is not full parity across external provider clients.
- **AstraForge**: Start in **Develop → Mission**. Define a goal and acceptance criteria, check scope, then review the plan, dependencies, source proposals and actual build/test evidence. Local toolchains or explicit authorized workers are prerequisites for relevant outputs.
- **AstraLab**: Open **Analyze** or the test bench. Use test generation and diagnosed failures, run configured tests and optional device journeys, and compare saved screenshots against a baseline. Real-device coverage depends on device and runner access.

### Additional offline customization

- **AstraBot and app UI**: AstraBot's appearance, interactions and idle animations work without a provider. Open **AstraBot actions → UI Designer** to preview, apply, undo or reset supported app-screen arrangements. Drag supported shortcuts, use accessible alternatives, and rescale or hide supported controls. Offline commands only affect existing UI preferences and cannot create or remove app features.
- **Visual Android XML drafts**: Open **Visual Studio → New Android layout**. Add and rearrange XML widgets. **Save draft** and **Restore draft** use encrypted data scoped to the workspace, while **Save layout** writes reviewed XML. The workspace draft survives navigation without writing source.
- **Phone build integrity**: Returned archives with unreadable/corrupt entries or missing/empty manifests are rejected. The ZIP integrity check is separate from Android's signature installation decision.

Manual and opt-in daily maintenance scans now keep up to 12 encrypted workspace source count snapshots. They contain only timestamps and counts, not source text or file paths, and compare two observations. Source trends are not substitute test results.

Mission completion wording and artifact export only claim verification when actual build/test and target-required evidence exists. Historical or incomplete state without that evidence is labeled for review, not animated as a success.

Phone builds, Mission bundles and selected APK previews now all verify complete bounded ZIP payloads and mandatory metadata before accepting them. Bundle validation requires both the nonempty manifest and BundleConfig.pb. This does not replace Android signing/trust checks. A requested matching-device UI journey cannot be satisfied by a launch-only result.


## Expanded roadmap (features 61–140)

The additional requested work is tracked independently of the original 60 items above. This is a scope and source inventory, not a claim that every system exists. Partial means an existing bounded route or component covers only part of the stated capability. Open means no verified implementation was found. Device/provider/remote service verification is tracked separately from code availability. Android permissions, kernel and architecture limits, data handling, explicit provider approval and dependency provenance remain mandatory; no quota, security or release-publication bypass.

### 0.14 — AstraRuntime

| # | Feature | Status | Evidence, entry point and remaining scope |
|---:|---|---|---|
| 61 | Universal Runtime Manager | Implemented | Develop → Local environments combines existing permission-gated supported runtime installation and environment actions with a real offline installed package/PATH/SDK inventory and verified installed JDK17/21 offline selection. Shared local preference change explicitly reviewed, missing package/tool remains unconfirmed, no unsupported architecture or build compatibility promises. |
| 62 | Isolated Linux Environments | Partial | Agent setup supports explicitly installed Debian through proot-distro; isolation is userspace, not a kernel security sandbox, and device testing is pending. |
| 63 | Virtual Development Desktop | Open | ExtensionHost can open code-server; no verified graphical Linux desktop/session transport. |
| 64 | Environment Snapshots | Open | Encrypted source snapshots exist; full runtime filesystem/configuration snapshot and compatible restore are not implemented. |
| 65 | Automatic Runtime Selection | Partial | Workbench → Build → Detect and select available runtime reads recognized project manifests and runs a permission-gated local presence probe for required native, Flutter, React Native, Node or Python tooling in that profile's saved environment. Selects only a unique present-tool draft; ambiguity/missing items stay manual. Installation and applying commands need review. Version constraints and actual compatibility remain unverified. |
| 66 | Dependency Sharing | Partial | Existing Gradle/Termux caches reuse compatible downloads; no explicit cross-project dependency pool with verified compatibility. |
| 67 | Environment Portability | Partial | Build profiles and build records describe commands/tool versions; no reproducible environment bundle import/export. |
| 68 | Native Binary Compatibility Scanner | Implemented | Develop → Local environments reads up to eight selected private-project headers offline; validates ELF class/machine/type/byte order, compares CPU ABI family with the device's advertised ABIs, and never executes a binary or claims loader/dependency compatibility. Windows/script and invalid/truncated formats are identified separately. |
| 69 | Adaptive Resource Allocation | Partial | DevelopmentRun checks low memory and battery, comparison parallelism adapts under battery saver; no proactive allocation across workloads. |
| 70 | Offline Development Packs | Open | Toolchains install network packages; no validated downloadable complete offline package bundle. |

### 0.14 — AstraMind

| # | Feature | Status | Evidence, entry point and remaining scope |
|---:|---|---|---|
| 71 | Intelligent Model Router | Partial | ProjectAutomation chooses configured workers from approved roles; no full complexity/capability/cost router. |
| 72 | Model Failover | Partial | Bounded retry and configured worker selection exist; no automatic cross-provider failover with explicit authorization and redacted data boundary. |
| 73 | AI Context Graph | Partial | ProjectLens, architecture memory, project decisions and context layers expose related facts; no maintained typed requirement/error/test graph. |
| 74 | Adaptive Reasoning Budget | Implemented | Mission has opt-in local structural difficulty allocation (quick/standard/complex initial request and estimated-text envelopes), visible before start and during run. Actual request/text accounting expands envelope only when observed demand needs it, never above existing 24-request or configured token hard limits; tier persists with mission and resumes from recorded counts. Uses task shape, criteria and target, not provider hidden reasoning or billing estimates. Manual fixed budget remains default. |
| 75 | AI Strategy Library | Implemented | Develop → Agents → Workflow can opt in to retain a reusable encrypted candidate only when every actual tool step completed and independently matched an explicit acceptance phrase; save a named historical workflow with exact recipe/selected-skill revisions, source fingerprint, timestamp and count. Load creates a nonexecuting draft with fresh approval on every step, rejects stale recipe/skill revisions; remove/erase without touching source. No raw tool output, automatic reuse or behavioral proof from literal checks. |
| 76 | Project-Specific AI Rules | Implemented | Chat → AstraBot actions → Project AI rules stores typed architecture/coding/testing instructions and exact protected file/subtree paths encrypted per workspace. Explicit sharing includes rules in actual Chat/Development model context; direct AI/tool mutations and AI application batches reject protected paths even under Full Access, guarded shell/package commands require fresh approval. Manual reviewed edits and external process sandbox limitations are explicit. |
| 77 | AI Learning from Corrections | Implemented | Chat → AstraBot actions → Saved AI corrections explicitly records user-authored topic and corrected guidance in encrypted workspace memory. Separate opt-in retrieves only bounded matching topics in real future Chat/Development requests; remove each at will. Off-by-default sharing, no model training, automatic retention, credential storage or cross-workspace reuse. |
| 78 | Semantic Code Search | Partial | ProjectLens/discover and symbol occurrences search lexical names and links; no semantic embedding/functionality search. |
| 79 | Predictive Impact Analysis | Partial | Project map Impact shows dependency links of selected files; not a verified predictive breakage or test selector. |
| 80 | AI Requirement Validator | Implemented | Mission acceptance criteria get the existing AI diff/check reviewer plus independent typed evidence rows for explicit build exit, test exit/count, exact eligible source path/literal, authorized matching-APK launch and exact user-reviewed journey expectations. Results persist in the encrypted mission snapshot, linked to the verified source fingerprint; unmet/unsupported explicit checks enter bounded repair and prevent completion/badge. Free-form criteria remain reviewer-only, never represented as independently proven. |

### 0.15 — AstraSwarm

| # | Feature | Status | Evidence, entry point and remaining scope |
|---:|---|---|---|
| 81 | Dynamic Agent Teams | Partial | Chat comparisons and Mission infer approved specialist roles from assigned paths; dynamic team assembly is bounded to configured workers. |
| 82 | Agent-to-Agent Negotiation | Partial | Workbench debate compares authorized peer proposals with a judge; no general conflict negotiation or edit arbitration. |
| 83 | Independent Review Agents | Implemented | Mission option requires two configured reviewer-role API routes excluding every observed author/planner route. Approval shows both destinations and exact review input; no tools, no substitutions, separate recorded decisions, rejections block completion. |
| 84 | Agent Skill Discovery | Implemented | Agents → Skill discovery ranks installed skills locally against task terms, shows matching words and workspace selection eligibility. The actual Chat/Development agent context uses the same deterministic ranking for selected skills only and retains the selected catalog; discovery never installs or silently grants skills, calls a model or executes tools. |
| 85 | Cross-Device Agents | Open | Configured remote build worker is not a remote agent transport with device identity and delegated tool scope. |
| 86 | Agent Performance Ranking | Implemented | Develop → Agents → Rankings persists encrypted per-workspace observed local workflow recipe-revision acceptance rates from actual executed tool results and explicit required output phrases (no declined/quarantined/no-evidence sample, no subjective model score). Separate recipe revision fingerprints, pass/fail counts, elapsed time including approvals, minimum three samples for rank, bounded history and erase. Different task difficulties and behavioral correctness remain unproven; no provider or remote-agent quality ranking. |
| 87 | Agent Simulation | Implemented | Agents → Workflow editor → Simulate workflow runs a pure dry-run over actual validated draft recipes, selected skills, current tool permissions, Plan mode and review prerequisites. Optionally hypothesize one failed step to see dependent blocks and independent eligibility. No tool execution, approvals, model calls, charges or state changes. |
| 88 | Human Intervention Queue | Implemented | Agents → Interventions joins actual Chat/Development unresolved review titles in an encrypted workspace queue, distinguishes active requests from interrupted/restarted tasks, permits clearing interrupted entries only. Approval/rejection resolves the original gate; restarting can never inherit approval and requires a fresh review. No review bodies or secrets stored. |
| 89 | Agent Budget Controller | Partial | Mission token/command/time limits and comparison concurrency work; per-agent monetary budget and global queue accounting remain. |
| 90 | Continuous Integration Agents | Open | Local build diagnostics and repair exist; no authorized repository CI event ingestion and unattended investigation. |

### 0.15 — AstraBridge

| # | Feature | Status | Evidence, entry point and remaining scope |
|---:|---|---|---|
| 91 | Full MCP Client | Open | No verified general MCP discovery/transport/schema/approval client integration. |
| 92 | MCP Server | Open | No externally exposed authenticated MCP server; must not expose local workspace tools without per-resource authorization. |
| 93 | ACP Integration | Open | Configured CLI routes are not a verified Agent Client Protocol adapter. |
| 94 | Universal Plugin SDK | Partial | astra-plugin-1 declarative tool package SDK has an offline manifest example, validated typed actions, namespaced actual tool catalog, dependency resolution, install/update/enable/remove and explicit approval. No arbitrary native binary/executable plugin SDK or universal compatibility. |
| 95 | Plugin Dependency Manager | Implemented | Declarative Astra plugin packages support bounded exact/caret stable semantic versions, local dependency graph resolution, missing/incompatible/cyclic dependency and namespaced-tool collision detection, reviewed version-increased disabled updates, explicit dependency enable order and refusal to remove/disable required packages. Encrypted single registry commit, no automatic downloads, downgrades or arbitrary native dependencies. |
| 96 | Plugin Sandbox | Partial | Declarative astra-plugin-1 tool packages cannot supply executable code, arbitrary shell or unscoped tools; namespaced actions resolve only selected workspace plugins and must pass typed validation, fresh approval, underlying tool scope and existing workspace protections. No sandbox for arbitrary executable/native third-party plugins. |
| 97 | Webhook Engine | Open | No verified authenticated external event intake or replay-resistant workflow triggering. |
| 98 | External API Automation | Implemented | Services → API flow saves reusable public HTTPS request sequences. Agents → Workflow supports a revision-bound API sequence graph node with prerequisites, dry run, up to 24 actual requests per workflow and fresh approval of every resolved URL/body, stops on decline or unmet status. Actual HTTP statuses recorded, no raw responses to model, no automatic retry/strategy reuse, no credentials stored in graph. Credential-bearing calls remain manual session-only in Services; arbitrary connectors or autonomous remote mutation not supported. |
| 99 | Custom AI Tool Builder | Implemented | Develop → Agents → Custom tools creates a per-workspace encrypted declarative schema (exact string/integer/boolean parameters, bounded literal templates) for enabled existing read/list/find/search/web/create/write actions. Saved disabled; selection exposes schema in CATALOG and normal AI calls AGENT custom:id with strict JSON. Compiled invocation always demands fresh explicit review, underlying tool scope/permissions/checkpoints still apply, no Plan/comparison execution, arbitrary shell/eval or executable plugins. Preview only and removal supported. |
| 100 | Plugin Marketplace | Implemented | Develop → Agents → Plugin marketplace discovers bundled offline declarative packages or an explicitly reviewed public HTTPS catalog; searchable package/version listings, newer local version indicator, same-origin bounded manifest fetch, exact SHA-256 and ID/version validation, actual disabled install/update through dependency and permission review. Catalog checksum is not publisher authentication; no automatic downloads/activation, credentials, public publication or arbitrary executable plugin compatibility. |

### 0.16 — AstraCanvas

| # | Feature | Status | Evidence, entry point and remaining scope |
|---:|---|---|---|
| 101 | Visual Compose Designer | Partial | VisualStudio can inspect supported layouts and LayoutDesigner generates XML; no verified editable native Compose component builder. |
| 102 | Flutter Visual Designer | Open | No supported visual Flutter widget editor with live rendering. |
| 103 | React Visual Designer | Open | No verified visual React component construction/synchronization. |
| 104 | Bidirectional Code Synchronization | Partial | XML visual drafts and guarded source saves exist; no reverse round-trip for supported source trees without loss. |
| 105 | Design System Generator | Implemented | Visual studio → Project design system: four explicit colors, typography sizes, spacing and corner radius, live sample and measured text contrast gate, reviewed no-overwrite generation of reusable Compose Material3 theme/tokens/button/heading or web CSS tokens and component classes. Import inside a compatible project; generated source is not automatically inserted into application logic. |
| 106 | Figma Integration | Open | No authorized Figma design/image transport with explicit token and scope. |
| 107 | Responsive Layout Simulator | Partial | Visual → Layout preview now renders supported saved Compose/XML component approximations under actual logical phone, landscape, tablet, folded and unfolded foldable viewport constraints, scales to fit and simulates 100/130/200% text. Does not emulate hinge/OS, source logic or Flutter/React runtime; full visual designer integration remains open. |
| 108 | Animation Timeline Editor | Implemented | Visual studio → Animation timeline offline editor: up to 12 positioned keyframes, duration, opacity, scale, rotation, scrub and timed linear preview, encrypted saved draft, reviewed no-overwrite Android animator XML or CSS source generation. Apply generated resource to a target View or CSS component in project code; arbitrary animations and native project runtime previews remain out of scope. |
| 109 | AI Asset Generator Integration | Open | Image attachments/vision review exist; no verified external asset generation integration and consent. |
| 110 | Accessibility Simulator | Partial | Test bench → Devices → Accessibility inspects a complete actual foreground authorized Android app hierarchy locally for potential missing labels and sub-48dp tap targets at measured density, excludes passwords/other packages, reads font scale, reports only ordinal/class/counts. No screen text retained, commands/mutations/model use beyond explicit read-only ADB probe. Static contrast checks also exist; real TalkBack, merged semantics and contrast verification remain open. |

### 0.17 — AstraCloud

| # | Feature | Status | Evidence, entry point and remaining scope |
|---:|---|---|---|
| 111 | Remote Development Workspaces | Partial | BuildProfiles supports reviewed trusted SSH/container builds of selected files; no full remote workspace editor/session. |
| 112 | Cross-Device Synchronization | Partial | WorkspaceSync links private and external SAF paths, Git transfer exists; cross-device project/settings/progress reconciliation remains. |
| 113 | Distributed Build Workers | Partial | One configured reviewed trusted build worker runs compatible scripts and returns a requested artifact; no multi-worker scheduling. |
| 114 | Remote Android Emulator | Open | ADB inspection supports authorized devices but no verified remote emulator provisioning/display/input session. |
| 115 | Peer-to-Peer Project Transfer | Partial | Workspace archives and Git transfers move source via explicit share/import; no authenticated peer-to-peer transport. |
| 116 | Real-Time Collaborative Editing | Open | Existing local editor and linked storage sync do not offer concurrent multi-user edit reconciliation. |
| 117 | Remote Terminal Sessions | Partial | Termux/external and configured SSH commands work within their supported scopes; no reconnectable remote terminal protocol. |
| 118 | Encrypted Project Backup | Implemented | Develop → Project health & dependencies → Encrypted project backup creates an authenticated AES-256-GCM project source/asset bundle (12–256 character passphrase, PBKDF2-HMAC-SHA256 with 600,000 iterations, fresh salt and nonce), verifies chosen document read-back, and authenticates before bounded transactional extraction into a new folder only. Offline, 16 MiB source / 5,000 entries, no plaintext ZIP on disk, excludes Git history, caches, signing/recovery/machine state; no account/chat/settings export. SAF destination availability is user/device-dependent. |
| 119 | Hybrid Execution Scheduler | Partial | BuildProfiles.hybridBuild probes local requirements and can use authorized worker after review; no durable scheduler across projects/devices. |
| 120 | Development Session Handoff | Partial | Mission and chat/source checkpoints resume locally; no portable authenticated cross-device session transfer. |

### 0.18 — AstraShield

| # | Feature | Status | Evidence, entry point and remaining scope |
|---:|---|---|---|
| 121 | Static Security Analysis | Implemented | Develop → Project health → Static source security review scans bounded eligible saved Android manifest/XML/Kotlin/Java, Python and JavaScript/TypeScript sources against dedicated prioritized rules (TLS, cleartext/debug/export, WebView, SQL/shell/serialization/DOM and crypto risks), reporting exact path/line and remediation context without raw matching source. Encrypted last evidence with source fingerprint and erase. Offline heuristic lexical review; no taint proof, binary/dependency coverage, security guarantee, auto-repair or network. |
| 122 | Dependency Vulnerability Monitoring | Implemented | Develop → Project health → Dependency advisory watch explicitly approves exact fixed direct Maven package versions for a once-daily foreground OSV check while Develop is open and idle, persisted encrypted across reopening. Changed eligible coordinate list pauses before any network request until reapproval. Bounded per-query pagination, validated advisory IDs/dates, result fingerprint and changed/failed/last-check evidence, disable/erase. No source/credentials, transitive/catalog/dynamic dependency coverage, auto-fixes, or background service. |
| 123 | Secret Scanner | Implemented | Develop → Project health → Scan local credential patterns checks bounded private workspace text/config files, prioritizes local environment settings, excludes signing material/caches, records only redacted path and match count (no source/values, no networking or auto-repair), and reports skipped files and pattern/false-positive limitations. |
| 124 | Software Bill of Materials | Implemented | Project health provides declared offline inventory plus explicitly reviewed actual Gradle offline selected-configuration dependency report. Strict bounded parser records selected Maven versions, supported direct/transitive and local-project dependency edges, constraints skipped, observed source fingerprint and incomplete CycloneDX scope; refuses unresolved/stale/truncated/ambiguous reports. Preview reviewed new JSON file without overwrite. No entire application, installed-artifact or non-Gradle dependency proof. |
| 125 | License Compatibility Checker | Implemented | Develop → Project health → Dependency license policy review reads a selected local CycloneDX 1.4–1.7 or SPDX 2.x JSON inventory and checks declared/concluded expressions against an editable exact SPDX-ID policy. Handles AND/OR, flags missing/custom/exception or conflicting declared/concluded evidence and lists potential policy conflicts and allowed alternatives. Offline; reports source fingerprint, coverage and limitations; no invented licenses, legal compatibility determination, network, or automatic remediation. |
| 126 | Transactional AI Changes | Implemented | ProjectHistory applyRevisions/recoverTransaction journals reviewed coordinated source edits and interrupted recovery; paired chat/source checkpoints use these guarded transactions. External effects are not rolled back. |
| 127 | Build Provenance | Partial | Workbench recorded build checks eligible source and manifest fingerprints, observed tool versions, trusted command and fresh output digest; observes post-build sources and rejects changed-input reproduction. Preview reviewed local unsigned structured receipt, no overwrite/signing/upload; older receipts label integrity unknown. Other build paths and standard signed provenance remain open. |
| 128 | AI Tool Injection Defense | Implemented | Local high-signal screening normalizes untrusted tool output, detects attempted authority override, private disclosure, concealment and embedded tool protocols, withholds suspicious content before the next model request and records a dedicated warning. Chat/agent turns stop even under Full Access; Development commands stop on quarantine. Native workspace proposal context excludes suspicious selected files, marks their paths write-protected, and native read/search tools withhold suspicious payloads. User requests are not screened; manual private inspection stays separate. Heuristic coverage is not comprehensive and false positives require local review. |
| 129 | Project Integrity Monitor | Implemented | Develop → Project health → Important-file integrity baseline records up to twenty approved safe saved text fingerprints privately, then opt-in open-project watch checks every minute while idle. Shows changed/missing/unreadable paths and last checked time; logs only meaningful changed result, no background service, source retention, auto-repair or network. |
| 130 | Automatic Regression Bisector | Implemented | Develop → Project health → Regression bisector reviews full passing/failing commit hashes and trusted test command, checks real endpoints, bisects up to 32 first-parent transitions in fresh detached temp worktrees, retests adjacent candidate/parent, rejects timeout or non-0/1 outcomes. No branch switch or original source changes; identifies candidate under monotonic assumption, not root cause or OS sandbox. |

### 0.19 — AstraDeploy

| # | Feature | Status | Evidence, entry point and remaining scope |
|---:|---|---|---|
| 131 | Deployment Pipeline Designer | Partial | WorkflowGraphDesigner real manual agent DAG and reviewed actions; no deployment-specific environment/target pipeline. |
| 132 | Google Play Integration | Partial | ReleasePanel/Desk validate signing artifacts, draft and export listing, link Play Console; no authenticated Play publishing/testing API integration. |
| 133 | Backend Deployment | Partial | ServicePanel generates local Flask starter/deployment files and supports reviewed service/API requests; no verified deployed backend workflow. |
| 134 | Database Migration Manager | Partial | SQLite inspection and generated backend schema exist; no reviewed, reversible database migration lifecycle. |
| 135 | Environment Configuration | Implemented | Develop → Project health → Project environment configuration stores encrypted per-workspace dev/staging/prod profiles with selected non-secret ASTRA_CFG_ values actually exported in mission and recorded build commands. Secret references contain only ASTRA_SECRET_ inherited variable names, excluded from AI/automatic commands; a separately reviewed private local build/test may resolve them in the command process, stops if missing, and does not add output to AI history. No secret values, arbitrary shell variable names, cloud vault, or automatic deployment. |
| 136 | Feature Flag Manager | Implemented | Develop → Project health → Project feature flags edits independent Development/Staging/Production booleans, manages names and active environment, and applies a reviewed transaction for a canonical manifest plus real generated Kotlin, JavaScript ESM or Python module. Existing unrelated/edited generated outputs or stale manifests are rejected. User imports generated module, builds/tests; no remote toggle, API key, secret, or automatic deployment. |
| 137 | Crash Reporting Integration | Partial | DeviceInspection/logcat offers local diagnostic logs; no authenticated production crash service retrieval and triage. |
| 138 | Automated Release Rollback | Open | No verified external deployment rollback; local project/source restore does not undo distribution. |
| 139 | API Contract Testing | Implemented | Develop → Services → API explorer → API contract tests verifies saved actual JSON request/response fixtures and observed status against an explicit supported OpenAPI 3.0 schema subset (strict bounded parser, local references, types, required fields, arrays, enums, size and numeric bounds). One reviewed public HTTPS GET can validate a live response without storing body; encrypted per-workspace case settings and last evidence include schema/fixture fingerprints. Unsupported constructs stop instead of passing; no header/query validation, other dialects, recursive schema or remote API access without user review. |
| 140 | Production Feedback Loop | Open | Local tasks and development review exist; no authenticated production issue ingestion linked to development tasks. |

### Flagship integration systems and release sequence

| Flagship | Status | Evidence and remaining scope |
|---|---|---|
| Astra Time Machine | Partial | Encrypted source slots, paired chat/source checkpoints, transcript forks, project recovery records and history exist. Need complete recoverable configuration/progress coverage and explicit separation of irreversible external effects. |
| Astra Autonomous Mode | Partial | Mission supports persisted goal, bounded worker graph, review, build/test evidence, correction/repair and recovery within supported local/approved routes. Need stronger interruption/limits handling, independent review guarantees and authorized remote worker parity. |
| Astra AI Operating Layer | Partial | Chat tools, local agents, Workbench and Mission share many permission checks and source transaction primitives. Need unified typed capability/recovery/event APIs across Runtime/Mind/Swarm/Bridge/Canvas/Cloud/Shield/Deploy. |
| Astra Digital Twin | Partial | Local architecture and dependency map, symbol occurrences, project decisions, test/build health and mission graph exist. Need unified typed requirement/schema/screen/error/test graph with incremental updates and evidence-based change impact. |
| Astra Unlimited Workflow | Partial | Existing local workflows, queues and scoped providers have budgets, retries and context compression. Need authorized provider scheduling/failover, deduplication and supported provider caching with transparent usage; never evade provider quotas or access restrictions. |

Milestone order requested: 0.13 original; 0.14 Runtime/Mind; 0.15 Swarm/Bridge; 0.16 Canvas; 0.17 Cloud; 0.18 Shield; 0.19 Deploy; 0.20 Time Machine/Digital Twin; 1.0 stable integrated. A version label is not proof of functional completeness. Do not advertise or publish a completed release until the actual feature acceptance and regression gates are satisfied. Optional remote/provider flows require authorized configured infrastructure; local/offline operation remains available wherever supported.


### Chat rendering lifecycle regression safeguard

The API26 instrumentation run for `6d094380` observed Compose runtime slot-table disposal failure at the existing shell review tap test (no assertion failure). Short markdown now parses directly with remembered stable block keys, while large background parses remain bound to their exact source and cannot retain a stale clickable code-review control after message replacement. Added a replacement/review regression fixture; exact CI verification required.

Visual editor lifecycle guard: collapsing the motion/design panels retains unsaved in-memory previews; orientation uses bounded saveable state (motion draft remains explicitly unapplied until reviewed file creation), animation playback stops when collapsed/recreated. Encrypted motion draft still requires the separate Save draft action; neither panel writes automatically.

External request automation safety regression: each saved API sequence action now reviews the exact canonical resolved HTTPS URL and strict JSON body, expected status and bearer-presence indicator before the network call. A declined step sends nothing for that step and reports that earlier steps may already have completed. Reject unresolved/malformed variables, invalid JSON, fragment/control paths; no bearer bytes in review or status summaries. Existing ordered ID substitution and stop-on-status checks retained and expanded.

K–O gate correction: renamed only the newly introduced project token model to ProjectThemePalette to avoid collision with existing AstraCode DesignPalette UI enum; all original customization storage and tests retained. Corrected exact main commit cc1b21b.
