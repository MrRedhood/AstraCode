package com.astracode.app

internal enum class CanvasFramework(val suffix:String) { COMPOSE(".kt"), FLUTTER(".dart"), REACT(".jsx") }
internal enum class CanvasKind { TITLE,TEXT,INPUT,BUTTON,CHECK,SWITCH,SPACE }
internal data class CanvasItem(val id:Int,val kind:CanvasKind,val label:String)
internal data class CanvasDraft(val framework:CanvasFramework,val packageName:String,val items:List<CanvasItem>) {
    fun requireValid() {
        require(packageName.matches(Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+")) && packageName.split('.').none{it in setOf("as","break","class","continue","do","else","false","for","fun","if","in","interface","is","null","object","package","return","super","this","throw","true","try","typealias","typeof","val","var","when","while")})
        require(items.size in 1..40 && items.map{it.id}.distinct().size==items.size)
        items.forEach { require(it.id in 1..1000000 && it.label.length<=120 && it.label.none(Char::isISOControl) && cleaned(it.label)==it.label && it.label.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8)==it.label) }
    }
}
private fun canvasLiteral(label:String):String=buildString {
    append('"')
    label.forEach { ch ->
        when(ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '$' -> append("\\u0024")
            else -> if(ch.code>126)append("\\u"+ch.code.toString(16).padStart(4,'0')) else append(ch)
        }
    }
    append('"')
}
private const val canvasBegin="    // ASTRA CANVAS ITEMS"
private const val canvasEnd="    // END ASTRA CANVAS ITEMS"
private fun CanvasItem.source(framework:CanvasFramework):String {
    val value=canvasLiteral(label);val type=canvasLiteral(kind.name)
    return when(framework) {
        CanvasFramework.COMPOSE->"        key($id) { AstraCanvasItem($id, $type, $value, onAction) }"
        CanvasFramework.FLUTTER->"        AstraCanvasItem(key: ValueKey($id), id: $id, kind: $type, label: $value, onAction: onAction),"
        CanvasFramework.REACT->"        <AstraCanvasItem key={$id} id={$id} kind={$type} label={$value} onAction={onAction} />"
    }
}
internal fun generateCanvas(draft:CanvasDraft):String {
    draft.requireValid()
    val items=draft.items.joinToString("\n"){it.source(draft.framework)}
    return when(draft.framework) {
        CanvasFramework.COMPOSE->"""package ${draft.packageName}

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun AstraCanvasScreen(onAction: (Int) -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
$canvasBegin
$items
$canvasEnd
    }
}

@Composable
private fun AstraCanvasItem(id: Int, kind: String, label: String, onAction: (Int) -> Unit) {
    var value by rememberSaveable { mutableStateOf("") }
    var checked by rememberSaveable { mutableStateOf(false) }
    when (kind) {
        "TITLE" -> Text(label, style = MaterialTheme.typography.headlineSmall)
        "TEXT" -> Text(label)
        "INPUT" -> OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), label = { Text(label) })
        "BUTTON" -> Button({ onAction(id) }, Modifier.fillMaxWidth()) { Text(label) }
        "CHECK" -> Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked, { checked = it }); Text(label) }
        "SWITCH" -> Row(verticalAlignment = Alignment.CenterVertically) { Switch(checked, { checked = it }); Text(label) }
        "SPACE" -> Spacer(Modifier.height(16.dp))
    }
}
"""
        CanvasFramework.FLUTTER->"""import 'package:flutter/material.dart';

class AstraCanvasScreen extends StatelessWidget {
  const AstraCanvasScreen({super.key, this.onAction});
  final void Function(int)? onAction;
  @override
  Widget build(BuildContext context) => ListView(
    padding: const EdgeInsets.all(16),
    children: [
$canvasBegin
$items
$canvasEnd
    ],
  );
}

class AstraCanvasItem extends StatefulWidget {
  const AstraCanvasItem({super.key, required this.id, required this.kind, required this.label, this.onAction});
  final int id;
  final String kind, label;
  final void Function(int)? onAction;
  @override
  State<AstraCanvasItem> createState() => _AstraCanvasItemState();
}
class _AstraCanvasItemState extends State<AstraCanvasItem> {
  bool checked = false;
  @override
  Widget build(BuildContext context) {
    final label = widget.label;
    Widget item;
    switch (widget.kind) {
      case 'TITLE': item = Text(label, style: Theme.of(context).textTheme.headlineSmall); break;
      case 'TEXT': item = Text(label); break;
      case 'INPUT': item = TextField(decoration: InputDecoration(labelText: label)); break;
      case 'BUTTON': item = ElevatedButton(onPressed: () => widget.onAction?.call(widget.id), child: Text(label)); break;
      case 'CHECK': item = CheckboxListTile(value: checked, title: Text(label), onChanged: (v) => setState(() => checked = v ?? false)); break;
      case 'SWITCH': item = SwitchListTile(value: checked, title: Text(label), onChanged: (v) => setState(() => checked = v)); break;
      default: item = const SizedBox(height: 16);
    }
    return Padding(padding: const EdgeInsets.only(bottom: 8), child: item);
  }
}
"""
        CanvasFramework.REACT->"""import React, { useState } from 'react';

export default function AstraCanvasScreen({ onAction = () => {} }) {
  return (
    <section style={{ display: 'flex', flexDirection: 'column', gap: 8, padding: 16 }}>
    {/* ASTRA CANVAS ITEMS */}
$items
    {/* END ASTRA CANVAS ITEMS */}
    </section>
  );
}

function AstraCanvasItem({ id, kind, label, onAction }) {
  const [value, setValue] = useState('');
  const [checked, setChecked] = useState(false);
  switch (kind) {
    case 'TITLE': return <h2>{label}</h2>;
    case 'TEXT': return <p>{label}</p>;
    case 'INPUT': return <label>{label}<input value={value} onChange={e => setValue(e.target.value)} /></label>;
    case 'BUTTON': return <button type="button" onClick={() => onAction(id)}>{label}</button>;
    case 'CHECK': return <label><input type="checkbox" checked={checked} onChange={e => setChecked(e.target.checked)} />{label}</label>;
    case 'SWITCH': return <label><input type="checkbox" role="switch" checked={checked} onChange={e => setChecked(e.target.checked)} />{label}</label>;
    default: return <div aria-hidden="true" style={{height: 16}} />;
  }
}
"""
    }
}

/** Accept only the known generated component grammar. Any altered helper/source is refused, never overwritten. */
internal fun parseCanvas(framework:CanvasFramework,source:String):CanvasDraft? = runCatching {
    require(source.length in 1..50000)
    val packageName=if(framework==CanvasFramework.COMPOSE)source.lineSequence().first().removePrefix("package ") else "com.astra.canvas"
    val begin=if(framework==CanvasFramework.REACT)"    {/* ASTRA CANVAS ITEMS */}" else canvasBegin
    val end=if(framework==CanvasFramework.REACT)"    {/* END ASTRA CANVAS ITEMS */}" else canvasEnd
    val lines=source.lines()
    val start=lines.indexOf(begin);val finish=lines.lastIndexOf(end)
    require(start>=0 && finish in start+2..start+41)
    val pattern=when(framework) {
        CanvasFramework.COMPOSE->Regex("""        key\((\d+)\) \{ AstraCanvasItem\((\d+), ("[A-Z]+"), (".*"), onAction\) }""")
        CanvasFramework.FLUTTER->Regex("""        AstraCanvasItem\(key: ValueKey\((\d+)\), id: (\d+), kind: ("[A-Z]+"), label: (".*"), onAction: onAction\),""")
        CanvasFramework.REACT->Regex("""        <AstraCanvasItem key=\{(\d+)\} id=\{(\d+)\} kind=\{("[A-Z]+")\} label=\{(".*")\} onAction=\{onAction\} />""")
    }
    val items=lines.subList(start+1,finish).map { line ->
        val match=requireNotNull(pattern.matchEntire(line))
        val (id,key,kind,label)=match.destructured
        require(id==key)
        CanvasItem(id.toInt(),CanvasKind.valueOf(ContractJson(kind).parse() as String),ContractJson(label).parse() as String)
    }
    CanvasDraft(framework,packageName,items).also { require(generateCanvas(it)==source) }
}.getOrNull()
