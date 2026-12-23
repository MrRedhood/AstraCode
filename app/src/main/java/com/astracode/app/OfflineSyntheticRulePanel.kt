package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

@Composable
internal fun OfflineSyntheticRulePanel(workspace:String,enabled:Boolean,onGenerate:(OfflineDbGrid)->Unit){
    var rules by remember(workspace){mutableStateOf(defaultOfflineSyntheticFields)}
    var field by remember(workspace){mutableStateOf("")}
    var type by remember(workspace){mutableStateOf(OfflineSyntheticKind.INTEGER)}
    var min by remember(workspace){mutableStateOf("0")}
    var max by remember(workspace){mutableStateOf("100")}
    var choices by remember(workspace){mutableStateOf("active,inactive")}
    var seed by remember(workspace){mutableStateOf("42")}
    var count by remember(workspace){mutableStateOf("20")}
    var error by remember(workspace){mutableStateOf("")}
    SectionHeading("Synthetic dataset rules")
    Note("Create deterministic invented test data. Field types and ranges are configurable; no real contact details or AI. User-entered choice values must be test values. Decimal bounds are integer hundredths.")
    rules.forEach{r->
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(r.name+" · "+r.kind.name+(if(r.kind in setOf(OfflineSyntheticKind.INTEGER,OfflineSyntheticKind.DECIMAL))" · "+r.minimum+"…"+r.maximum else if(r.kind==OfflineSyntheticKind.CHOICE)" · "+r.choices.joinToString() else ""),Modifier.weight(1f))
            TextButton({rules=rules-r},enabled=enabled){Text("Remove rule")}
        }
    }
    OutlinedTextField(field,{field=it.take(64)},label={Text("New field name")},enabled=enabled)
    Row(Modifier.horizontalScroll(rememberScrollState())){
        OfflineSyntheticKind.entries.forEach{kind->FilterChip(type==kind,{type=kind},{Text(kind.name)},enabled=enabled)}
    }
    if(type in setOf(OfflineSyntheticKind.INTEGER,OfflineSyntheticKind.DECIMAL)){
        OutlinedTextField(min,{min=it.take(8)},label={Text("Minimum")},enabled=enabled)
        OutlinedTextField(max,{max=it.take(8)},label={Text("Maximum")},enabled=enabled)
    }
    if(type==OfflineSyntheticKind.CHOICE)OutlinedTextField(choices,{choices=it.take(2200)},label={Text("Comma separated test choices")},enabled=enabled)
    OutlinedButton({
        try{
            val range=type in setOf(OfflineSyntheticKind.INTEGER,OfflineSyntheticKind.DECIMAL)
            val candidate=OfflineSyntheticField(field,type,if(range)min.toInt()else 0,if(range)max.toInt()else 100,
                if(type==OfflineSyntheticKind.CHOICE)choices.split(',').map{it.trim()}else emptyList())
            require(rules.none{it.name.equals(candidate.name,true)})
            rules=rules+candidate;field="";error=""
        }catch(_:Exception){error="Check unique field name, range and test choices."}
    },enabled=enabled&&rules.size<16){Text("Add synthetic field rule")}
    OutlinedTextField(seed,{seed=it.take(11)},label={Text("Deterministic integer seed")},enabled=enabled)
    OutlinedTextField(count,{count=it.take(3).filter(Char::isDigit)},label={Text("Record count (1–200)")},enabled=enabled)
    OutlinedButton({
        try{onGenerate(syntheticOfflineRows(seed.toInt(),count.toInt(),rules));error=""}catch(_:Exception){error="Check rules, integer seed and record count."}
    },enabled=enabled&&rules.isNotEmpty()){Text("Generate synthetic test records")}
    if(error.isNotBlank())Note(error)
}
