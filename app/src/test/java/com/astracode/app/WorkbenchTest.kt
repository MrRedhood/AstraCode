package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorkbenchTest {
    private fun rejected(block:()->Any?) { assertTrue(runCatching { block() }.isFailure) }
    private val sample = mapOf("base/Stock.kt" to "class Stock", "domain/Order.kt" to "class Order(val stock: Stock)",
        "ui/Basket.kt" to "class Basket(val order: Order)", "tests/BasketTest.kt" to "fun testBasket() = Basket()")
    @Test fun tracksTransitiveDependenciesAndNavigation() {
        val graph = ProjectLens(sample)
        assertEquals(3,graph.affected(setOf("base/Stock.kt"))["tests/BasketTest.kt"])
        assertTrue("BasketTest" in graph.impact(setOf("base/Stock.kt")))
        assertTrue("domain/Order.kt" in graph.context("Change the Stock"))
        assertTrue(graph.matches("Order").any { it.kind=="class" && it.line==1 })
    }
    @Test fun cyclesAndForbiddenImports() {
        val lens = ProjectLens(sample+("base/Stock.kt" to "class Stock(val basket: Basket)"))
        assertEquals(4,lens.affected(setOf("ui/Basket.kt")).size)
        assertTrue(lens.violations("base/ -> ui/").any { "Basket.kt" in it })
        rejected { lens.violations("domain") }
    }
    @Test fun indexesBackendDefinitions() {
        val lens=ProjectLens(mapOf("server.py" to "@app.post('/register')\ndef add():\n    db('CREATE TABLE IF NOT EXISTS users(x)')"))
        assertTrue(lens.matches("/register").any { it.kind=="API" })
        assertTrue(lens.matches("users").any { it.kind=="table" })
        assertTrue(lens.matches("add").any { it.kind=="def" })
    }
    @Test fun importFlagsMissingToolsAndDeviceConstraints() {
        val files=mapOf("app/build.gradle.kts" to "android { compileSdk = 34; minSdk = 27; externalNativeBuild {} }",
            "app/src/main/AndroidManifest.xml" to """<uses-feature android:name="android.hardware.camera"/>""")
        val output=importReport(files)
        for (text in listOf("camera","SDK 34","NDK","older devices","Missing Gradle wrapper")) assertTrue(text,text in output)
    }
    @Test fun profilesCoverCommonStacks() {
        assertEquals(DevProfile.REACT,DevProfile.detect(setOf("android/build.gradle","package.json")))
        assertEquals(DevProfile.FLUTTER,DevProfile.detect(setOf("pubspec.yaml")))
        assertEquals(DevProfile.WEB,DevProfile.detect(webStarter.keys))
        assertEquals(DevProfile.PYTHON,DevProfile.detect(setOf("server.py")))
        DevProfile.entries.forEach { checkedOutput(it.output) }
        assertTrue("JAVA_HOME" in envScript(mapOf("jdk" to "/opt/jdk 17")))
        rejected { envScript(mapOf("sdk" to "/fake; echo oops")) }
    }
    @Test fun reproducibilityDetectsDifferentInputsAndOutputs() {
        val src=sample+("app/build.gradle.kts" to "initial")
        val old=buildRecord(src,"build","jdk",mapOf("app.apk" to "h"))
        val next=buildRecord(src+("app/build.gradle.kts" to "changed"),"build","jdk",mapOf("app.apk" to "g"))
        assertTrue("Outputs" in compareRecords(old,next))
        assertTrue("Dependencies" in compareRecords(old,next))
        assertTrue("match" in compareRecords(old,old))
    }
    @Test fun workersRequireAnExplicitDestinationAndSafeNames() {
        fun script(host:String,image:String,path:String="out.apk") =
            workerScript(host,image,"podman",listOf("a.kt"),"echo 'demo'",path,"0123456789ab")
        assertTrue("StrictHostKeyChecking=yes" in script("dev@host",""))
        assertTrue("--cap-drop=ALL" in script("","image:v1"))
        rejected { script("","") }
        rejected { script("-oProxyCommand=x","") }
        rejected { script("dev","img;echo") }
        rejected { script("dev","","a/../outside") }
    }
    @Test fun recipeSharingRetainsActionsAndNoTrust() {
        for (item in agentCatalog) {
            val raw=item.packageText()
            assertEquals(item,importedAgent(raw))
            assertFalse("trusted" in raw)
        }
        rejected { importedAgent(agentCatalog.first().packageText().replace("LIST","AGENT other")) }
    }
    @Test fun templateFilesCanPassSourceProtection() {
        val root=java.io.File("src/main/assets/backend").takeIf { it.exists() } ?: java.io.File("app/src/main/assets/backend")
        val files=requireNotNull(root.listFiles())
        assertTrue(files.size>=5)
        for (file in files) assertEquals(file.name,file.readText(),cleaned(file.readText()))
        webStarter.forEach { (path,body) -> assertEquals(path,body,cleaned(body)) }
    }
    @Test fun workflowsRequireEarlierPrerequisites() {
        val flow=listOf(FlowNode("one","",emptySet(),false),FlowNode("two","input",setOf(1),true,true))
        assertEquals(flow,parseFlow(flowText(flow)))
        rejected { parseFlow(flowText(listOf(flow.last()))) }
    }
    @Test fun benchmarksNeverRunCommands() {
        val data=JSONObject().put("marker","ASTRA").put("fix","return a + b")
            .put("list","""ASTRA_TOOL {"name":"LIST","input":""}""")
            .put("file","""ASTRA_TOOL {"name":"CREATE","input":"sample.txt","replacement":"ready"}""")
        assertEquals(4,scoreProbe(data.toString()).size)
        data.put("file","""ASTRA_TOOL {"name":"TERMINAL","input":"echo hi"}""")
        assertFalse("File creation" in scoreProbe(data.toString()))
    }
    @Test fun lessonsPrioritizeRelevantRepairs() {
        assertEquals("Gradle wrapper",relevantLessons(listOf("Python package","Gradle wrapper"),"Fix gradle wrapper"))
        assertEquals("",relevantLessons(listOf("React"),"Android"))
    }
    @Test fun onlyAuthorizedDevicesAreSelected() {
        val list=pairedDevices("Exit 0\nList of devices attached\none\tdevice\ntwo offline\nthree unauthorized\nip:5555 device\n")
        assertEquals(listOf("one","ip:5555"),list)
        rejected { adbPrefix("id; echo") }
        rejected { appFileCommand("id","my.app","../unsafe",true) }
        assertTrue("run-as my.app" in appFileCommand("id","my.app","db",false))
    }
    @Test fun recorderExcludesPasswordFieldsAndOtherApps() {
        fun node(label:String,secret:Boolean=false,pkg:String="my.app") =
            """<node package="$pkg" text="$label" password="$secret" enabled="true" bounds="[0,0][24,12]"/>"""
        val labels=screenLabels(node("Inbox")+node("password",true)+node("Other",false,"other.app"),"my.app")
        assertEquals(mapOf("Inbox" to TapPoint(12,6)),labels)
    }
    @Test fun parsesRealisticDeviceMetricsWithoutInventingValues() {
        val m=metrics("TOTAL PSS: 10400 TOTAL RSS: 18000\n 5.2% 2233/my.app: 3% user\nJanky frames: 2 (3%)\nTotalTime: 703\nCrashes-in-buffer\n2")
        assertEquals("10400",m["PSS · KiB"])
        assertEquals("5.2%",m["CPU"])
        assertEquals("2",m["Crashes in log"])
        assertFalse("P90" in m)
    }
    @Test fun cloudCredentialsStayOnProviderDomains() {
        assertEquals("https://my.supabase.co",cloudOrigin(CloudService.Supabase,"https://my.supabase.co/"))
        rejected { cloudOrigin(CloudService.Firebase,"https://firebaseio.com.example.com") }
        rejected { cloudOrigin(CloudService.Firebase,"http://db.firebaseio.com") }
        rejected { httpsRoot("https://example.com/path") }
    }
    @Test fun workflowUsesIdsAndStopsOnFailedStatus() {
        val steps=listOf(RequestStep("POST","/items","{}",201),RequestStep("GET","/items/{{previous.id}}","",200))
        val hits=mutableListOf<String>()
        runBlocking {
            requestSequence("https://example.org",steps,"", review={true}) { url,method,_,_ ->
                hits.add(url)
                if(method=="POST") 201 to """{"id":7}""" else 200 to "{}"
            }
        }
        assertEquals("https://example.org/items/7",hits.last())
        hits.clear()
        rejected { runBlocking { requestSequence("https://example.org",steps,"", review={true}) { url,_,_,_ -> hits.add(url); 500 to "" } } }
        assertEquals(1,hits.size)
        rejected { steps[0].copy(path="//other.example").validate() }
        rejected { substitutePrevious("{{previous.id}}",JSONObject().put("id","/../token")) }
    }
    @Test fun externalRequestReviewSeesResolvedPayloadBeforeEachSendAndStopsOnDecline() {
        val steps=listOf(RequestStep("POST","/items","{}",201),
            RequestStep("PATCH","/items/{{previous.id}}", """{"id":"{{previous.id}}"}""",200))
        val reviewed=mutableListOf<ReviewedRequestStep>()
        val sent=mutableListOf<String>()
        rejected { runBlocking {
            requestSequence("https://example.org",steps,"test-session-token",review={ step ->
                reviewed+=step
                assertFalse(step.details().contains("test-session-token"))
                reviewed.size==1
            }) { url,_,_,headers ->
                sent+=url
                assertEquals("Bearer test-session-token",headers["Authorization"])
                201 to """{"id":"abc_7"}"""
            }
        } }
        assertEquals(1,sent.size)
        assertEquals(2,reviewed.size)
        assertEquals("https://example.org/items/abc_7",reviewed.last().url)
        assertEquals("""{"id":"abc_7"}""",reviewed.last().body)
        assertTrue(reviewed.last().sendsBearer)
        var approvals=0
        rejected { runBlocking {
            requestSequence("https://example.org",listOf(steps.first().copy(body="{} {}")),"",
                review={approvals++;true}) { _,_,_,_->error("Must never send malformed body") }
        } }
        assertEquals(0,approvals)
        rejected { substitutePrevious("{{previous.id}}",JSONObject().put("id",true)) }
        rejected { steps.first().copy(path="/items#hidden").validate() }
    }

    @Test fun translationEscapesXmlAndPreservesFormatTokens() {
        val raw=updateString(null,"items","A & B · %1${'$'}d")
        assertEquals("A & B · %1${'$'}d",stringTable(raw)["items"])
        assertEquals("C %1${'$'}d",stringTable(updateString(raw,"items","C %1${'$'}d","%1${'$'}d"))["items"])
        rejected { updateString(raw,"items","none","%s") }
        rejected { xmlRoot("<!DOCTYPE a><a/>") }
        rejected { localeFile("app","../../") }
    }
    @Test fun accessibilityAndLiteralExtraction() {
        val files=mapOf("app/src/main/res/layout/demo.xml" to """<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"><ImageButton android:focusable="false" android:layout_height="22dp"/><TextView android:text="Title" android:textColor="#eeeeee" android:background="#ffffff"/></LinearLayout>""")
        val issues=accessibility(files)
        assertEquals(4,issues.size)
        assertEquals("Title",literals(files,"app").single().value)
        assertEquals(21.0,contrast("#000000","#ffffff"),.01)
    }
}
