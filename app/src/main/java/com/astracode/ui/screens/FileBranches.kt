package com.astracode.ui.screens

import com.astracode.ui.models.AtelierFileItem

internal data class Branch(val item: AtelierFileItem, val depth: Int, val open: Boolean)
internal data class FolderContents(val children: List<AtelierFileItem>, val failed: Boolean = false)

// Flatten only visible branches so the entire tree has one scroll position and one lazy list.
internal fun fileBranches(roots: List<AtelierFileItem>, expanded: Set<String>,
    folders: Map<String,FolderContents>, order: FileOrder): List<Branch> = buildList {
    val seen = hashSetOf<String>()
    val remaining = ArrayDeque<Pair<AtelierFileItem,Int>>()
    roots.asReversed().forEach { remaining.addLast(it to 0) }
    while (remaining.isNotEmpty()) {
        val (item,depth) = remaining.removeLast()
        if (!seen.add(item.path)) continue
        val open = item.isDirectory && item.path in expanded
        add(Branch(item,depth,open))
        if (open) {
            val children = folders[item.path]?.children ?: continue
            folderView(children,"",order).asReversed().forEach { remaining.addLast(it to depth+1) }
        }
    }
}
