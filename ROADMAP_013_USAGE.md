# AstraCode 0.13 roadmap usage and verification map

Status labels match [continuity.md](continuity.md). This map explains the current supported route for each feature and where a requested capability is still partial.

1. **Interactive AstraBot** (Implemented): Chat → tap AstraBot to open quick actions; the avatar works offline.
2. **Emotion engine** (Partial): Use Explorer, editor and Chat normally; active tools override local idle and user signals. Some active expressions still come from captions.
3. **Voice conversations** (Partial): In Chat, Dictate inserts Android speech recognition into the draft. Send it, then open the assistant reply’s Message options → Read aloud offline. Requires an installed offline Android voice, with manual turns and no continuous session.
4. **Floating AstraBot** (Implemented): Long-press and drag the floating AstraBot. Accessibility actions move to corners or reset position.
5. **Robot customization** (Implemented): Chat → AstraBot → Customize AstraBot. Pick accent and an accessory; idle sequence editing is in Animation studio.
6. **Robot-to-agent interaction** (Partial): Chat → compare model agents. AstraBot's team strip shows actual assigned, received and failed replies; it is not a global agent messenger.
7. **Mini robot mode** (Implemented): Settings → Editor → Mini AstraBot in editor, then open a file and tap the small character to open Chat.
8. **Achievement animations** (Implemented): Successful Gradle commands and completed, evidenced Missions show AstraBot badges. Merely streaming or printing “success” cannot trigger them.
9. **Smart suggestions** (Implemented): Chat → AstraBot actions → Suggested next. It may open tool activity or Tasks, or fill a blank review draft without sending.
10. **Robot Animation Studio** (Implemented): Chat → AstraBot → Animation studio. Choose poses, use Idle sequence to order and time beats, preview, then Use idle sequence.
11. **Autonomous goal engine** (Partial): Develop → Mission. Enter a goal and acceptance criteria, choose a target and explicitly start. Review evidence and current device/provider availability.
12. **AI task dependency graph** (Implemented): Develop → Mission → Show task dependencies. Read each task's prerequisites, wave and validated checkpoint state.
13. **Self-correction engine** (Partial): Develop → Mission uses bounded retries, selected dependency refresh and source guards. Review the actual failure before retrying.
14. **AI confidence estimation** (Partial): Develop → Mission → Verification evidence. Read command exits, fresh test count, artifact fingerprints and authorized device results separately; no probability score.
15. **Autonomous test generation** (Partial): Analyze → Focused test generation may propose a new Kotlin test from one reviewed source. Preview and save it, configure the project's tests and run separately from Develop.
16. **Smart context compression** (Implemented): Chat → AstraBot → Older chat memory. Off by default; enable bounded excerpts explicitly. Turn off and erase to remove them.
17. **Long-term project knowledge** (Partial): Project health & dependencies → Refresh architecture memory. Chat → AstraBot → Project architecture memory or Project decisions to review and separately opt in to model sharing.
18. **Multi-model consensus** (Partial): Chat → compare a team with Offer a consensus review. Review the exact excerpts and recipient before approving a separate synthesis.
19. **Automatic agent specialization** (Partial): Develop → Mission generates proposed specialist assignments. Existing mission and agent settings still govern scopes and tools.
20. **Autonomous task resumption** (Partial): Develop → Mission → Resume reattaches to verified work when source/settings have not changed. Interrupted commits require review.
21. **Interactive tool timeline** (Partial): In a Chat reply, open Actions. Expand an action to inspect available timing/status, move origin or a safe file link; blocked tool attempts show reasons.
22. **Live code diff streaming** (Partial): Use the live Chat activity and post-action source diffs. Continuous model-generation patch streaming is not yet complete.
23. **Chat checkpoints** (Implemented): Chat → AstraBot → Chat and source checkpoint. Save a paired point, review affected paths and restore into a new chat branch with guarded source edits.
24. **Branching conversations** (Implemented): Chat message menu → Branch from here. The original chat remains and previous tools do not replay.
25. **Multi-model chat rooms** (Partial): Chat → Team/Compare answers. Use two to four independent model routes in one turn; no persistent freely conversing AI room.
26. **AI response comparison** (Partial): After Team/Compare answers produces at least two replies, choose AstraBot actions → Review model comparison. Compare independent responses or proposed diff blocks side by side. The comparison does not run tests or apply patches.
27. **Chat-to-task conversion** (Implemented): Chat message menu → Save as project task. Open AstraBot → Project tasks to reopen or draft a saved item.
28. **Intelligent error cards** (Partial): Build and test exposes compiler problems and source jumps. Chat notices show errors; broader typed suggested-fix cards remain incomplete.
29. **Context inspector** (Partial): Chat → AstraBot → Inspect chat context after a completed turn. See separate recent/older chat, project decisions and project architecture layers with attachment counts; not raw prompt/provider logs.
30. **Token and cost dashboard** (Partial): Project health & dependencies → Resources & usage. Read provider/model and saved comparison-agent costs where known; absent prices are not billed totals.
31. **Project-wide symbol index** (Partial): Workbench → Project map → Scan project and compatibility. Pick a symbol, open References, and tap a saved source match to jump. Java, Kotlin and JavaScript/TypeScript matches are lexical, not scope-resolved.
32. **Intelligent code completion** (Partial): Type in the editor; compatible source text and language rules yield local completion candidates. Tap a candidate to insert without changing unrelated ranges.
33. **Real-time error detection** (Partial): Settings → Editor → Local JSON and XML syntax checks. Tap the issue line to jump; compiler diagnostics appear separately after builds.
34. **Split editor** (Partial): In a wide (900 dp or more) project editor with two open source tabs, choose Open split reference. View one editable buffer alongside a read-only file; Edit this file swaps which buffer is active.
35. **Code minimap** (Implemented): Use the editor’s wide minimap, or enable Show minimap on phones in Settings. Tap, drag or adjust the accessible range to jump.
36. **Visual Git history** (Implemented): Source control → Git → Commit graph. Select local commits and compare a merge against each parent without fetching or editing refs.
37. **Dependency conflict resolver** (Partial): Project health & dependencies → Dependency graph or Preview dependency change. Mission retries selected Gradle dependency resolution failures.
38. **Automatic project migration** (Partial): Develop → Migrate project supplies an editable goal and test scope. Inspect and approve migrations; no general automatic safe upgrade is promised.
39. **Integrated performance profiler** (Partial): Test bench → Performance. Choose an authorized device and package, sample metrics, and optionally pin a local baseline for matching data.
40. **Visual debugger** (Partial): Device, Logcat & SQLite or the test bench provide safe inspections and stack evidence. General breakpoints, stepping and variable watches are not complete.
41. **Agent supervisor** (Partial): Develop → Mission shows phase, worker graph, limits, evidence and interruption recovery. Global cross-workspace supervision is incomplete.
42. **Agent resource manager** (Partial): Develop settings limit commands, tokens and time. Settings → parallel comparison requests limits team concurrency and Battery Saver reduces it.
43. **Agent communication bus** (Partial): Chat team handoffs and Mission prerequisites transmit actual results; progress and dependency edits show this. No generic send-anywhere bus.
44. **Agent capability registry** (Partial): Open the agent's enabled tools/permissions. The capability registry describes available and approval-gated app operations; native provider negotiation remains partial.
45. **Agent recovery manager** (Partial): Reopen a paused Mission and review its saved worker state before resuming. Previously validated parallel workers are not replayed; only unfinished work is retried.
46. **Agent evaluation engine** (Partial): Use Agents benchmarks or a Mission’s actual developer checks to evaluate outputs. General reusable scoring criteria are still partial.
47. **Agent versioning** (Implemented): Agents → select a local agent and view its version history. Compare or restore an earlier verified definition; approval settings are rechecked.
48. **Agent workflow templates** (Partial): Agents → workflow editor/templates. Load an editable local template and inspect its approved actions and prerequisites.
49. **Agent execution isolation** (Partial): Mission workers propose assigned files independently; model comparisons are read-only. External Termux tools are not isolated at OS level.
50. **Agent activity dashboard** (Partial): Use the current Mission, workflow and Chat team progress views. No unified dashboard for every workspace’s active agent.
51. **AI app factory** (Partial): New workspace → Offline Notes or Offline Tasks. Choose a reusable project and generate it locally, then customize/build through the normal flow.
52. **Screenshot-to-app engine** (Partial): Visual Studio → target image and current image. With explicit approval a vision model can draft source; offline baseline compares images without a model.
53. **Voice-to-app development** (Implemented): Develop → Dictate mission goal. Use your Android recognizer, review/edit the transcript, use it as the draft, then explicitly start the mission.
54. **Autonomous bug hunter** (Partial): Analyze or Project health → run a local maintenance check. Review findings and ask for defensive fixes; no continuous verified-fix service.
55. **AI plugin generator** (Partial): Extensions/Plugins → Generate testable editor snippets from safe templates. Preview/export/install the declarative snippet pack; no executable plugin generator.
56. **Visual workflow automation** (Partial): Agents → Workflow editor. Add or reorder supported steps, inspect prerequisite ordering and approve actions when required; no general trigger graph.
57. **Local environment manager** (Partial): Toolchains and Develop profiles select local runtimes and configured commands. Setup may need explicit network and package approval; no general reproducible environment solution.
58. **Smart build accelerator** (Partial): Build profiles, Gradle cache and reports reuse selected local dependencies and outputs. No complete content-addressed shared build cache.
59. **Autonomous release assistant** (Partial): Preview built app → select a signed APK → Export APK review. Release Desk also helps review manifest/version and draft a listing. Verify and approve packaging/signing separately; the report is not a signature trust verdict.
60. **AI project health monitor** (Partial): Project health & dependencies → Run health check, then compare saved build, test and lint outcomes from equivalent configured checks. No scheduled scanner or unattended repair.

## Major systems

- **AstraCore**: A common execution and review layer, used through Chat tools and supported Workbench and Develop actions. Inspect a completed action's structured execution or policy outcome. This is not full parity across external provider clients.
- **AstraForge**: Start in **Develop → Mission**. Define a goal and acceptance criteria, check scope, then review the plan, dependencies, source proposals and actual build/test evidence. Local toolchains or explicit authorized workers are prerequisites for relevant outputs.
- **AstraLab**: Open **Analyze** or the test bench. Use test generation and diagnosed failures, run configured tests and optional device journeys, and compare saved screenshots against a baseline. Real-device coverage depends on device and runner access.

## Additional offline customization

- **AstraBot and app UI**: AstraBot's appearance, interactions and idle animations work without a provider. Open **AstraBot actions → UI Designer** to preview, apply, undo or reset supported app-screen arrangements. Drag supported shortcuts, use accessible alternatives, and rescale or hide supported controls. Offline commands only affect existing UI preferences and cannot create or remove app features.
- **Visual Android XML drafts**: Open **Visual Studio → New Android layout**. Add and rearrange XML widgets. **Save draft** and **Restore draft** use encrypted data scoped to the workspace, while **Save layout** writes reviewed XML. The workspace draft survives navigation without writing source.
- **Phone build integrity**: Returned archives with unreadable/corrupt entries or missing/empty manifests are rejected. The ZIP integrity check is separate from Android's signature installation decision.

Use [continuity.md](continuity.md) for recorded checks, partial implementation details and unresolved dependencies.
