package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.ActivityKind
import com.astracode.filesystem.WorkspaceStorage

/** Refresh only already-open saved buffers after a native Git operation.
 * A fresh read also replaces the filesystem's cache, including same-size writes
 * with the same timestamp. Read errors force reload, never infer deletion. */
internal fun gitRefreshOpenFiles(storage: WorkspaceStorage, cleanTabs: Map<String,String>): Map<String,ActivityKind> =
    buildMap {
        for ((path, before) in cleanTabs) {
            if (runCatching{WorkspaceSafety.validatePath(path)}.isFailure) continue
            val exists=runCatching{storage.exists(path)}
            if(exists.getOrNull()==false){put(path,ActivityKind.DELETED);continue}
            val fresh=runCatching{storage.readTextFresh(path)}.getOrNull()
            if(fresh==null||fresh.wasRepaired||fresh.hadLeadingBom||fresh.text!=before)put(path,ActivityKind.EDITED)
        }
    }
