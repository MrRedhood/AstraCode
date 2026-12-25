package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.appearanceStore
import com.astracode.ui.theme.glass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AstraExperienceSettingsPanel(workspace:AstraWorkspaceSettings?,designs:AstraDesignStore?){
    val context=LocalContext.current
    val current=rememberAstraExperience()
    val appearance=appearanceStore()
    var notice by remember{mutableStateOf("")}
    var accent by remember(current.accent){mutableStateOf(current.accent)}
    var surface by remember(current.surface){mutableStateOf(current.surface)}
    var foreground by remember(current.foreground){mutableStateOf(current.foreground)}
    var icon by remember(current.icon){mutableStateOf(current.icon)}
    fun save(next:AstraExperiencePrefs){
        runCatching{AstraExperienceStore.save(context,next)}.onSuccess{notice="Experience settings saved locally."}.onFailure{notice=it.message.orEmpty().take(300)}
    }
    SectionHeading("Configuration profiles")
    Note("Choose how AstraCode behaves on this device. Profiles never grant permissions or modify project files.")
    Column(Modifier.fillMaxWidth().selectableGroup(),verticalArrangement=Arrangement.spacedBy(8.dp)){
        ExperienceProfile.entries.forEach{profile->
            val selected=current.profile==profile
            val colors=MaterialTheme.colorScheme
            val shape=MaterialTheme.shapes.medium
            val (symbol,description)=when(profile){
                ExperienceProfile.CODING->Icons.Outlined.Code to "Keep your base workspace settings."
                ExperienceProfile.DEBUGGING->Icons.Outlined.BugReport to "Enable local syntax checks and terminal keys."
                ExperienceProfile.PERFORMANCE->Icons.Outlined.Speed to "Reduce optional motion, buffer and worker use."
                ExperienceProfile.BATTERY->Icons.Outlined.BatteryFull to "Apply the same resource limits as Performance."
            }
            Row(Modifier.fillMaxWidth().clip(shape)
                .background(if(selected)colors.primaryContainer else colors.surface)
                .border(1.dp,if(selected)colors.primary else colors.outlineVariant,shape)
                .selectable(selected,role=Role.RadioButton,onClick={save(current.copy(profile=profile))})
                .heightIn(min=60.dp).testTag("experience-profile-"+profile.name)
                .padding(horizontal=12.dp,vertical=10.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Box(Modifier.size(38.dp).clip(shape)
                    .background(if(selected)colors.primary else colors.secondaryContainer),contentAlignment=Alignment.Center){
                    Icon(symbol,null,Modifier.size(20.dp),
                        tint=if(selected)colors.onPrimary else colors.onSecondaryContainer)
                }
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    Text(profile.label,style=MaterialTheme.typography.titleSmall,
                        color=if(selected)colors.onPrimaryContainer else colors.onSurface)
                    Text(description,style=MaterialTheme.typography.bodySmall,
                        color=if(selected)colors.onPrimaryContainer else colors.onSurfaceVariant)
                }
                RadioButton(selected,onClick=null)
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical=3.dp).glass(radius=13).heightIn(min=48.dp)
        .toggleable(current.focus,role=Role.Switch,onValueChange={save(current.copy(focus=it))})
        .padding(horizontal=10.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
        Text("Distraction-free focus",Modifier.weight(1f))
        Switch(current.focus,onCheckedChange=null)
    }
    Note("Focus hides optional presentation controls and pauses decorative animation. Core navigation, errors and approval prompts remain reachable.")
    Text("Motion policy",style=MaterialTheme.typography.bodySmall)
    FlowRow(Modifier.fillMaxWidth().selectableGroup(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        ExperienceMotion.entries.forEach{m->
            FilterChip(current.motion==m,{save(current.copy(motion=m))},{Text(m.label)},
                modifier=Modifier.heightIn(min=48.dp).testTag("experience-motion-"+m.name))
        }
    }
    Note("Android reduced-motion setting and measured thermal, battery and RAM pressure always take priority.")
    SectionHeading("One-handed controls")
    Note("Optional bottom-edge controls duplicate existing actions for one-handed access. They reserve screen space and never sit over code. Controls hide while the on-screen keyboard is open.")
    FlowRow(Modifier.fillMaxWidth().selectableGroup(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        ExperienceReach.entries.forEach{hand->
            FilterChip(current.reach==hand,{save(current.copy(reach=hand))},{Text(hand.label)},
                modifier=Modifier.heightIn(min=48.dp).testTag("experience-reach-"+hand.name))
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical=3.dp).glass(radius=13).heightIn(min=48.dp)
        .toggleable(current.touchHaptic,role=Role.Switch,onValueChange={save(current.copy(touchHaptic=it))})
        .padding(horizontal=10.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){Text("Reach control haptics");Note("Use Android touch feedback for explicit reach shortcuts, respecting system settings.")}
        Switch(current.touchHaptic,onCheckedChange=null)
    }
    Row(Modifier.fillMaxWidth().padding(vertical=3.dp).glass(radius=13).heightIn(min=48.dp)
        .toggleable(current.nativePointer,role=Role.Switch,onValueChange={save(current.copy(nativePointer=it))})
        .padding(horizontal=10.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){Text("Mouse and stylus minimap preview");Note("Hover over the minimap where supported. Normal typing, taps, selection and stylus input are never intercepted.")}
        Switch(current.nativePointer,onCheckedChange=null)
    }
    SectionHeading("Advanced theme studio")
    Note("Choose accent, surface, foreground and icon/text colors for the app frame and Material controls. Actual core colors must pass minimum contrast before application.")
    fun normalize(text:String)=text.uppercase().take(7)
    OutlinedTextField(accent,{accent=normalize(it)},singleLine=true,label={Text("Accent #RRGGBB")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(surface,{surface=normalize(it)},singleLine=true,label={Text("Surface #RRGGBB")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(foreground,{foreground=normalize(it)},singleLine=true,label={Text("Text #RRGGBB")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(icon,{icon=normalize(it)},singleLine=true,label={Text("Icon & secondary text #RRGGBB")},modifier=Modifier.fillMaxWidth())
    val valid=experienceContrastValid(accent,surface,foreground,icon)
    if(valid){
        fun color(hex:String)=Color(0xFF000000L or hex.removePrefix("#").toLong(16))
        val shape=MaterialTheme.shapes.medium
        Column(Modifier.fillMaxWidth().clip(shape).background(color(surface)).border(1.dp,color(icon),shape).padding(12.dp),
            verticalArrangement=Arrangement.spacedBy(6.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                Box(Modifier.width(4.dp).height(22.dp).background(color(accent)))
                Text("Readable theme sample",Modifier.weight(1f),color=color(foreground),style=MaterialTheme.typography.titleMedium)
            }
            Text("Accent action",color=color(accent))
            Text("Icon and secondary text",color=color(icon))
        }
    }else Note("Enter four valid #RRGGBB values with at least 4.5:1 contrast against the base and raised surface.")
    Button({save(current.copy(customColors=true,accent=accent,surface=surface,foreground=foreground,icon=icon))},
        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),enabled=valid){Text("Apply custom theme colors")}
    OutlinedButton({save(current.copy(customColors=false))},
        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),enabled=current.customColors){Text("Use existing palette")}
    Text("Interface font family",style=MaterialTheme.typography.bodySmall)
    FlowRow(Modifier.fillMaxWidth().selectableGroup(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        ExperienceFont.entries.forEach{family->
            FilterChip(current.font==family,{save(current.copy(font=family))},{Text(family.label)},
                modifier=Modifier.heightIn(min=48.dp).testTag("experience-font-"+family.name))
        }
    }
    Text("Interface typography scale "+current.uiScale+"%",style=MaterialTheme.typography.bodySmall)
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
        OutlinedButton({save(current.copy(uiScale=current.uiScale-5))},Modifier.heightIn(min=48.dp),enabled=current.uiScale>90){Text("Smaller")}
        OutlinedButton({save(current.copy(uiScale=current.uiScale+5))},Modifier.heightIn(min=48.dp),enabled=current.uiScale<120){Text("Larger")}
        TextButton({save(current.copy(uiScale=100))},Modifier.heightIn(min=48.dp),enabled=current.uiScale!=100){Text("Reset")}
    }
    Text("Interface corner style",style=MaterialTheme.typography.bodySmall)
    FlowRow(Modifier.fillMaxWidth().selectableGroup(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        ExperienceShape.entries.forEach{shape->
            FilterChip(current.shape==shape,{save(current.copy(shape=shape))},{Text(shape.label)},
                modifier=Modifier.heightIn(min=48.dp).testTag("experience-shape-"+shape.name))
        }
    }
    Text("Navigation icon style",style=MaterialTheme.typography.bodySmall)
    FlowRow(Modifier.fillMaxWidth().selectableGroup(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        ExperienceNavigationIcons.entries.forEach{style->
            FilterChip(current.navigationIcons==style,{save(current.copy(navigationIcons=style))},{Text(style.label)},
                modifier=Modifier.heightIn(min=48.dp).testTag("experience-nav-icon-"+style.name))
        }
    }
    Note("Applies to the actual bottom navigation and one-handed reach shortcuts. Icon color comes from the validated custom icon tint (selected navigation uses the accent).")
    SectionHeading("Optional AI and preview controls")
    Note("These preferences do not delete project data or change file permissions.")
    ExperienceModule.entries.filter{it in setOf(ExperienceModule.AGENTS,ExperienceModule.EXTENSIONS,ExperienceModule.PREVIEW)}.forEach{module->
        Row(Modifier.fillMaxWidth().padding(vertical=2.dp).glass(radius=14).heightIn(min=48.dp)
            .toggleable(module !in current.disabled,role=Role.Switch,onValueChange={on->
                save(current.copy(disabled=if(on)current.disabled-module else current.disabled+module))
            }).padding(horizontal=10.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Icon(when(module){
                ExperienceModule.VISUAL->Icons.Outlined.Palette
                ExperienceModule.AGENTS->Icons.Outlined.Hub
                ExperienceModule.EXTENSIONS->Icons.Outlined.Extension
                ExperienceModule.DEVICES->Icons.Outlined.PhoneAndroid
                ExperienceModule.SERVICES->Icons.Outlined.Dns
                ExperienceModule.QUALITY->Icons.Outlined.CheckCircle
                ExperienceModule.MAINTENANCE->Icons.Outlined.Handyman
                ExperienceModule.SNAPSHOTS->Icons.Outlined.History
                ExperienceModule.AUTOMATION->Icons.Outlined.AccountTree
                ExperienceModule.PREVIEW->Icons.Outlined.Visibility
                ExperienceModule.ANALYZE->Icons.Outlined.Search
                ExperienceModule.OPERATING->Icons.Outlined.Dashboard
            },null,tint=MaterialTheme.colorScheme.secondary,modifier=Modifier.size(22.dp))
            Column(Modifier.weight(1f)){Text(module.label);Note(module.description)}
            Switch(module !in current.disabled,onCheckedChange=null)
        }
    }
    AstraOfflineSettingsPanel()
    if(workspace!=null&&designs!=null)PortableExperienceControls(workspace,designs)
    if(notice.isNotBlank())Note(notice)
}

@Composable
private fun PortableExperienceControls(workspace:AstraWorkspaceSettings,designs:AstraDesignStore){
    val context=LocalContext.current
    val appearance=appearanceStore()
    val scope=rememberCoroutineScope()
    var status by remember{mutableStateOf("")}
    var pending by remember{mutableStateOf<AstraPortableExperience?>(null)}
    var backup by remember{mutableStateOf(AstraExperienceStore.prefs(context).getString("previous-portable",null))}
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        if(uri!=null)scope.launch{
            try{
                val text=captureAstraPortableExperience(context,appearance,workspace,designs).encode()
                withContext(Dispatchers.IO){requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use{it.write(text)}}
                status="Presentation-only experience settings exported."
            }catch(error:Exception){status=error.message.orEmpty().take(300)}
        }
    }
    val importer=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)scope.launch{
            try{pending=withContext(Dispatchers.IO){requireNotNull(context.contentResolver.openInputStream(uri)).use(::readAstraPortableExperience)}}
            catch(error:Exception){status=error.message.orEmpty().take(300);pending=null}
        }
    }
    SectionHeading("Portable experience settings")
    Note("Transfer approved themes, configuration profiles, optional module visibility, editor/terminal presentation and active native layouts. No API keys, account or provider identifiers, project source, chat history, workspace locations, inherited permissions, private signing keys or AstraOffline authorization.")
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
        OutlinedButton({export.launch("astracode-experience.json")},
            modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("Export experience settings")}
        OutlinedButton({importer.launch(arrayOf("application/json","text/plain"))},
            modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("Import experience settings")}
        if(backup!=null)OutlinedButton({
            pending=runCatching{AstraPortableExperience.decode(requireNotNull(backup))}.getOrNull()
            if(pending==null)status="Prior settings backup unavailable."
        },modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("Restore previous experience")}
    }
    if(status.isNotBlank())Note(status)
    pending?.let{candidate->
        AlertDialog(onDismissRequest={pending=null},title={Text("Apply reviewed experience preferences?")},
            text={Text(candidate.experience.profile.label+" · "+candidate.experience.motion.label+" · "+candidate.designs.size+" native layouts\n"+
                "Reach controls "+candidate.experience.reach.label+" · touch haptics "+candidate.experience.touchHaptic+" · navigation icons "+candidate.experience.navigationIcons.label+"\n"+
                "\n"+candidate.experience.disabled.size+" optional modules hidden/disabled. Existing privacy/permission settings stay unchanged. Previous presentation preferences saved for recovery.")},
            confirmButton={TextButton({
                runCatching{applyAstraPortableExperience(candidate,context,appearance,workspace,designs)}
                    .onSuccess{backup=AstraExperienceStore.prefs(context).getString("previous-portable",null);status="Experience preferences applied."}
                    .onFailure{status="Import did not complete. Restore previous experience if needed: "+it.message.orEmpty().take(200)}
                pending=null
            }){Text("Apply preferences")}},dismissButton={TextButton({pending=null}){Text("Cancel")}})
    }
}

@Composable
internal fun ExperienceSettingsSearch(categories:Set<String>,onCategory:(String)->Unit){
    val focus=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    var query by remember{mutableStateOf("")}
    OutlinedTextField(query,{query=it.take(100)},label={Text("Search settings")},
        leadingIcon={Icon(Icons.Outlined.Search,null,tint=MaterialTheme.colorScheme.primary)},
        trailingIcon=if(query.isNotBlank()) {{ IconButton({query=""}){Icon(Icons.Outlined.Close,"Clear search")} }} else null,
        singleLine=true,shape=MaterialTheme.shapes.large,
        modifier=Modifier.fillMaxWidth().testTag("experience-settings-search"))
    if(query.isNotBlank()){
        val results=searchExperienceSettings(query).filter{it.category in categories}
        if(results.isEmpty())Note("No matching setting")
        else Column(Modifier.fillMaxWidth().heightIn(max=150.dp).glass(radius=14).verticalScroll(rememberScrollState()).padding(4.dp)){
            results.take(20).forEach{entry->
                TextButton({
                    query=""
                    focus.clearFocus(force=true)
                    keyboard?.hide()
                    onCategory(entry.category)
                },Modifier.fillMaxWidth().heightIn(min=48.dp)){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Text(entry.title+" · "+entry.category,Modifier.weight(1f))
                        Icon(Icons.Outlined.ChevronRight,null,Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
