package com.astracode.app

import com.astracode.filesystem.FileManagementSystem
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExplorerDirectoryListingTest {
    @get:Rule val temp=TemporaryFolder()

    @Test fun listingMatchesOnlyOneStorageInstancePathAndRevision(){
        val root=temp.newFolder("workspace")
        FileManagementSystem(root.toPath()).use{source->
            source.createDirectory("src")
            source.writeText("src/old.txt","previous folder content")
            val listing=ExplorerDirectoryListing(source,"src",7,source.listDirectory("src"))
            assertSame(listing,currentExplorerDirectory(listing,source,"src",7))
            assertEquals(listOf("src/old.txt"),listing.entries.map{it.path})
            assertEquals(ExplorerDirectoryStatus.READY,listing.status)
            assertNull(currentExplorerDirectory(listing,source,"docs",7))
            assertNull(currentExplorerDirectory(listing,source,"src",8))
            FileManagementSystem(root.toPath()).use{anotherInstance->
                assertNull(currentExplorerDirectory(listing,anotherInstance,"src",7))
            }
            val failure=ExplorerDirectoryListing(source,"docs",8,failed=true)
            assertEquals(ExplorerDirectoryStatus.FAILED,currentExplorerDirectory(failure,source,"docs",8)?.status)
            assertEquals(ExplorerDirectoryStatus.READY,ExplorerDirectoryListing(source,"docs",8).status)
        }
    }
}
