# AstraAssets / AstraArchitect — Advanced Workstation features 361–380

Scope: local private project, stored sources and explicit user review for edits. This is a candidate implementation; verification is pending exact-revision integration CI. Screens: Workstations → AstraAssets and AstraArchitect.

| # | Capability | Supported workflow and limits |
|---|---|---|
| 361 | Vector Drawable Editor | Interactive rectangle/diamond/circle/custom path geometry, viewport preview and fill. Import and reviewed save of a single opaque 24×24 path. Complex drawables and multi-path/transformed/vector groups are refused, not discarded. |
| 362 | SVG Editor | Same native canvas and exact XML generation/edit for a single opaque 24×24 SVG path. No SVG WebView, external loading, scripts, gradients, transforms or general SVG authoring. |
| 363 | Adaptive Icon Generator | Inspect existing same-module supported vector or raster drawable, preview foreground/background, produce distinct adaptive-v26 and fallback legacy layers plus background XML via reviewed source transaction. Does not modify manifest or replace launcher automatically. |
| 364 | Image Compression Studio | Android decoder/encoder with explicit four-megapixel and 8 MiB bounds, max edge and format/quality, before/after pixels and actual bytes. New file only; verified staged no-overwrite publication. |
| 365 | Image Format Converter | same concrete PNG/JPG/WebP encode/preview/export, original retained. Animation/metadata/profile preservation unsupported; JPEG alpha loss disclosed. |
| 366 | Font Inspector | Inspect TTF/OTF sfnt using Android Typeface and native sample rendering, actual bounded Unicode cmap format 4/12 mapping count and supplied-character coverage, with maxp glyph validation. Other cmap formats unsupported; platform rendering can shape missing characters using fallback. |
| 367 | Color Palette Studio | local swatches and checked multi-color Android values XML generation. |
| 368 | Gradient Designer | two-stop color and angle controls, actual Canvas visual plus checked Android drawable XML. |
| 369 | Asset Reference Tracker | bounded saved-source filename/path and literal R.type.name/@type/name hits with path/line jumps. Dynamic and generated uses explicitly unknown. |
| 370 | Unused Resource Cleaner (partial) | explicit user-confirmed Trash for selected candidate with no found literal reference, fresh asset digest and source snapshot comparison. Cannot prove globally unused; no automated removal or XML container deletion. |
| 371 | UML Class Diagram Generator | bounded supported C-family/Python-like class/interface declarations and unique simple inheritance candidates with visual graph/links. Not a full compiler UML extractor. |
| 372 | Module Dependency Visualizer | literal Gradle project dependency calls between recognized build directories, directed graph and evidence. No dynamic Gradle or transitive resolution. |
| 373 | Circular Dependency Detector | actual DFS cycle evidence on observed literal module graph; no claim of full graph cycle absence. |
| 374 | Architecture Rule Validator | forbidden path-edge rules, persisted in existing architecture guardian setting, rescan freshness and observed links. Not full semantic enforcement. Existing mission guard remains independent. |
| 375 | Call Hierarchy Explorer | incoming/outgoing unique unqualified function name candidates in supported declaration regions, focus graph and source jumps. Overloads/membership/dispatch not guaranteed. |
| 376 | Data Flow Visualizer (partial) | bounded direct name-to-name val/var/let/const assignments shown as visual read→written names; no general interprocedural flow or taint semantics. |
| 377 | Navigation Graph Designer | inspect explicit Android Navigation XML destination/action links; add reviewed action between existing same-graph concrete destinations, checked ID and exact source, checkpoint. No dynamic/custom/Compose routing inference. |
| 378 | Architecture Decision Journal | create, reopen, remove project decisions/rationale in encrypted ProjectRecords; bounds and recognized secret refusal. |
| 379 | Complexity Heatmap | observed lines, decision-token counts and call candidate coupling, visually ranked files and aggregated nearest Gradle module estimates. Not cyclomatic complexity. |
| 380 | Technical Debt Dashboard | source TODO/FIXME/HACK markers, decision tokens and cross-file estimated coupling; relative visual hotspots and source jumps, not debt severity or historical trend. |

Unit fixtures include original source/target no-overwrite semantics, XML strict import and export, known module cycle and negative commented dependency, literal reference boundaries, inheritance, function/assignment observations, and local navigation action mutation. Android instrumentation visits each real focused station from Workbench, renders artwork/gradient, and exercises Android image conversion; CI and physical-phone performance remain to be verified.
