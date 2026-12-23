package com.astracode.app

import com.astracode.app.filesystem.FileManagementSystemAndroidTest
import com.astracode.app.terminal.TerminalCommandRunnerAndroidTest
import org.junit.runner.RunWith
import org.junit.runners.Suite

@RunWith(Suite::class)
@Suite.SuiteClasses(
    FileManagementSystemAndroidTest::class,
    TerminalCommandRunnerAndroidTest::class,
    AiChatScreenUiTest::class,
    StudioDeviceTest::class,
    OfflineDroidArtifactInstrumentedTest::class,
    RuntimeWorkbenchReachabilityUiTest::class,
    LocalAgentsUiTest::class,
    DevelopmentUiTest::class,
    BuiltAppPreviewUiTest::class,
    CodeMinimapUiTest::class,
    ScreenRegressionUiTest::class,
    EditorMiniAstraBotUiTest::class,
    BotExperienceUiTest::class,
    ProjectArchitectureUiTest::class,
    OlderChatMemoryUiTest::class,
    AstraWorkspaceSettingsUiTest::class,
    LocalEditorSyntaxUiTest::class,
    LocalSyntaxGrammarPersistenceTest::class,
    GitCommitGraphUiTest::class,
    VoiceMissionDraftUiTest::class,
    AndroidProductTemplateUiTest::class,
    ReusableFactoryUiTest::class,
    PairedChatCheckpointUiTest::class,
    MissionDependenciesUiTest::class,
    AstraBotActualActivityUiTest::class,
    AgentSkillScopeUiTest::class,
    LiveToolTimelineUiTest::class,
    ComparisonReviewUiTest::class,
    SplitEditorUiTest::class,
    GradleAlignmentUiTest::class,
    CrashErrorCardUiTest::class,
    EncryptedProjectBackupInstrumentationTest::class,
    LiveLspDiagnosticsUiTest::class,
    CustomToolScopeUiTest::class,
    McpToolScopeUiTest::class,
    ComponentCanvasUiTest::class,
    FrameworkCanvasPreviewUiTest::class,
    DeviceProvenanceKeyUiTest::class,
    TimeMachineUiTest::class,
    VaultHistoryAndroidTest::class,
    AstraOperationLedgerUiTest::class,
    ProviderCooldownUiTest::class,
    DatabaseMigrationUiTest::class,
    ProjectTransferUiTest::class,
    ProductionTaskUiTest::class,
    SandboxPluginEngineUiTest::class,
)
class AstraCodeInstrumentationTestSuite
