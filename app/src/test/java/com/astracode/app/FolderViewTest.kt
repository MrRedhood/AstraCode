package com.astracode.app

import com.astracode.ui.models.AtelierFileItem
import com.astracode.ui.screens.FileOrder
import com.astracode.ui.screens.folderView
import org.junit.Assert.assertEquals
import org.junit.Test

class FolderViewTest {
    @Test fun filtersAndSortsWithoutChangingDirectoryOrder() {
        val data = listOf(
            AtelierFileItem("x.kt", "x.kt", "KT", false, 40, "", modifiedAtMillis = 3),
            AtelierFileItem("a.kt", "a.kt", "KT", false, 10, "", modifiedAtMillis = 9),
            AtelierFileItem("src", "src", "Folder", true, 500, "", modifiedAtMillis = 6),
        )
        fun names(query: String, order: FileOrder) = folderView(data, query, order).map { it.path }
        assertEquals(listOf("a.kt", "x.kt"), names(".KT", FileOrder.NAME))
        assertEquals(listOf("src", "a.kt", "x.kt"), names("", FileOrder.NAME))
        assertEquals(listOf("x.kt", "a.kt", "src"), names("", FileOrder.SIZE))
        assertEquals(listOf("a.kt", "src", "x.kt"), names("", FileOrder.UPDATED))
        assertEquals(listOf("x.kt", "a.kt", "src"), names("", FileOrder.DEFAULT))
    }
}
