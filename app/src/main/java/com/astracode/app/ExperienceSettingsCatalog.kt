package com.astracode.app

import java.util.Locale

internal data class ExperienceSettingEntry(val title:String,val category:String,val keywords:String)
internal val experienceSettingCatalog=listOf(
    ExperienceSettingEntry("Display name","General","identity username profile rename"),
    ExperienceSettingEntry("Auto Save","General","autosave editor save files automatically"),
    ExperienceSettingEntry("Provider and model route","AI & Models","AI API provider model route connection"),
    ExperienceSettingEntry("Manage specialist team","Agents","worker agents team model roles"),
    ExperienceSettingEntry("Extensions","Plugins","snippets plugins code server marketplace"),
    ExperienceSettingEntry("Skills","Plugins","project instruction skill install"),
    ExperienceSettingEntry("Toolchains","Build & Run","compiler Gradle SDK JDK runtime package offline compilation"),
    ExperienceSettingEntry("Workspace management","Workspace","project repository folder open rename"),
    ExperienceSettingEntry("File recovery","Workspace","backup undo restore interrupted edits"),
    ExperienceSettingEntry("Shortcut row","Appearance","keyboard shortcuts toolbar programming keys"),
    ExperienceSettingEntry("Floating editor tools","Appearance","quick actions source snippets toolbar"),
    ExperienceSettingEntry("Floating chat button","Appearance","AstraBot assistant shortcut visibility"),
    ExperienceSettingEntry("Editor base font","Appearance","text size typography display readability"),
    ExperienceSettingEntry("Theme palette","Appearance","Nebula Plum Ink dark theme colors"),
    ExperienceSettingEntry("Appearance import and export","Appearance","JSON portable theme preferences restore"),
    ExperienceSettingEntry("CLI accounts","Account","Antigravity sign in model vendor login"),
    ExperienceSettingEntry("Tab indentation","Workspace controls","spaces tab keyboard indent formatting"),
    ExperienceSettingEntry("Local syntax checks","Workspace controls","JSON XML validation diagnostics"),
    ExperienceSettingEntry("Mini AstraBot and minimap","Workspace controls","editor robot map scroll small screen"),
    ExperienceSettingEntry("Explorer sort and dotfiles","Workspace controls","folder file order hidden"),
    ExperienceSettingEntry("Terminal typography","Workspace controls","shell font monospace text size"),
    ExperienceSettingEntry("Terminal scrollback","Workspace controls","console history lines RAM storage"),
    ExperienceSettingEntry("Terminal quick keys and AstraBot","Workspace controls","PTY Ctrl Alt Esc robot"),
    ExperienceSettingEntry("Token counts and parallel comparisons","Workspace controls","usage AI model concurrency limits"),
    ExperienceSettingEntry("AstraBot idle and privacy","Workspace controls","personality gesture touch sound haptic sleep animation visibility"),
    ExperienceSettingEntry("AstraBot UI Designer","Workspace controls","customize editor explorer terminal chat layout controls drag"),
    ExperienceSettingEntry("AstraTouch reach controls","Experience","one handed left right bottom edge navigation touch haptic mouse stylus pointer minimap hover"),
    ExperienceSettingEntry("Advanced color and icon theme","Experience","custom primary accent background foreground icon RGB contrast outlined filled navigation style"),
    ExperienceSettingEntry("Interface typography and shapes","Experience","font family text scale corners radius rounded sharp"),
    ExperienceSettingEntry("Configuration profiles","Experience","coding debugging performance battery RAM"),
    ExperienceSettingEntry("Focus mode and adaptive motion","Experience","distraction animations reduced thermal battery"),
    ExperienceSettingEntry("Feature control center","Experience","enable disable module visual devices agents extensions service"),
    ExperienceSettingEntry("Portable experience settings","Experience","JSON import export theme bot profiles layout settings no secrets"),
    ExperienceSettingEntry("AstraOffline","Experience","airplane mode offline internet block external network local development")
)
internal fun searchExperienceSettings(query:String):List<ExperienceSettingEntry>{
    val tokens=query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter{it.isNotBlank()}.take(10)
    if(tokens.isEmpty())return experienceSettingCatalog
    return experienceSettingCatalog.filter{entry->
        val text=(entry.title+" "+entry.category+" "+entry.keywords).lowercase(Locale.ROOT)
        tokens.all{text.contains(it)}
    }.sortedByDescending{entry->tokens.count{entry.title.lowercase(Locale.ROOT).contains(it)}}
}
