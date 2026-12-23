package com.astracode.app

import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.Dispatchers

import kotlin.math.sqrt
import kotlin.math.ln

private data class FunctionalConcept(val name:String,val query:Regex,val source:Regex)
private fun concept(name:String,query:String,source:String)=FunctionalConcept(name,Regex(query,RegexOption.IGNORE_CASE),Regex(source,RegexOption.IGNORE_CASE))
private val codeConcepts=listOf(
    concept("persistent storage","persist|database|save|store|remember|restart|offline data","\\b(?:RoomDatabase|SQLiteDatabase|SharedPreferences|DataStore|localStorage|indexedDB|sqlite3|writeText|writeBytes|insertOrThrow|FileOutputStream)\\b"),
    concept("network requests","network|internet|remote|http|fetch|download|upload|request","\\b(?:OkHttpClient|HttpURLConnection|Retrofit|fetch\\s*\\(|requests\\.(?:get|post)|urllib|WebSocket|Socket\\s*\\()"),
    concept("authentication","sign.?in|log.?in|auth|account|credential|identity","\\b(?:OAuth|Bearer|authenticate|signInWith|loginWith|verifyPassword|AuthProvider|CredentialManager|GoogleSignIn)\\b"),
    concept("cryptographic protection","encrypt|decrypt|security|secure|hash|sign|protect|integrity","\\b(?:Cipher\\s*\\.|AES|GCMParameterSpec|MessageDigest|Mac\\.getInstance|KeyStore|Signature\\.getInstance|PBKDF2)\\b"),
    concept("background scheduling","schedule|background|worker|periodic|alarm|retry later","\\b(?:WorkManager|CoroutineWorker|PeriodicWorkRequest|AlarmManager|ScheduledExecutorService|setInterval|JobScheduler|BackgroundService)\\b"),
    concept("asynchronous execution","async|concurrent|thread|parallel|coroutine|nonblocking","\\b(?:async\\s*[({]|CoroutineScope|Dispatchers\\.|ExecutorService|Promise\\.|Promise\\s*<|Thread\\s*\\(|await\\s+|suspend\\s+fun)"),
    concept("user navigation","navigate|screen|route|page|tab|back","\\b(?:NavController|NavHost|navigate\\s*\\(|onBackPressed|startActivity|Router|useNavigate|Link\\s+to)"),
    concept("user interface","interface|screen|layout|button|form|visual|display|design","\\b(?:Composable|TextView|LinearLayout|OutlinedTextField|Button\\s*\\(|Scaffold\\s*\\(|Widget\\s+build|React\\.createElement|<button|<div)"),
    concept("file operations","file|directory|folder|read|write|move|rename|delete","\\b(?:Files\\.(?:read|write|move|delete|walk)|FileInputStream|FileOutputStream|readText|writeText|DocumentFile|fs\\.(?:readFile|writeFile|rename))\\b"),
    concept("error recovery","error|failure|exception|recover|retry|rollback","\\b(?:catch\\s*\\(|runCatching|onFailure|except\\s+|rollback|RetryPolicy|retryWhen|Result\\.failure)"),
    concept("testing and validation","test|verify|assert|regression|validation|quality","(?:@Test\\b|assert(?:Equals|True|False|Throws)|unittest\\.TestCase|describe\\s*\\(|expect\\s*\\(|JUnit|assertThat)"),
    concept("configuration","setting|preference|configuration|option|environment","\\b(?:SharedPreferences|PreferenceManager|DataStore|System\\.getenv|process\\.env|os\\.environ|Settings\\.|BuildConfig)\\b"),
    concept("media playback","play|music|audio|sound|video|media|player","\\b(?:MediaPlayer|ExoPlayer|AudioTrack|MediaSession|SoundPool|HTMLAudioElement|AudioContext)\\b"),
    concept("camera and images","camera|image|photo|capture|picture|graphics|bitmap","\\b(?:CameraX|ImageCapture|BitmapFactory|Canvas\\s*\\(|ImageBitmap|ImageDecoder|drawImage|ImageView)"),
    concept("location","location|map|gps|coordinates|position|geography","\\b(?:LocationManager|FusedLocationProvider|Geocoder|Latitude|Longitude|navigator\\.geolocation)\\b"),
    concept("notifications","notify|notification|alert|remind|message alert","\\b(?:NotificationManager|NotificationCompat|NotificationChannel|notify\\s*\\(|showNotification)"),
    concept("build automation","build|compile|package|artifact|release|gradle|apk","\\b(?:assembleDebug|assembleRelease|GradleWrapper|gradlew|ProcessBuilder|aapt2|apksigner|buildTypes|compileSdk)\\b"),
    concept("source analysis","symbol|parse|syntax|code analysis|lint|index|reference","\\b(?:Parser|Lexer|SymbolTable|parseTree|LanguageServer|Diagnostic|Regex\\.findAll|findAll\\s*\\(|ASTNode)"),
    concept("data serialization","json|serialize|decode|encode|parse data|payload","\\b(?:JSONObject|JSONArray|Gson|Moshi|JsonSerializer|JSON\\.(?:parse|stringify)|json\\.(?:loads|dumps)|DataInputStream)\\b"),
    concept("permission boundaries","permission|access|approval|consent|authorize|scope","\\b(?:checkSelfPermission|requestPermissions|PermissionController|authorize\\s*\\(|gate\\.review|AccessControl|SecurityException)"),
    concept("accessibility","accessibility|screen reader|contrast|talkback|label","\\b(?:contentDescription|AccessibilityNodeInfo|semantics\\s*\\{|AccessibilityManager|aria-label|fontScale|contrastRatio)"),
    concept("internationalization","translation|locale|language|localization","\\b(?:Locale\\.|getString\\s*\\(|stringResource|ResourceBundle|i18n|gettext)"),
    concept("version control","git|branch|commit|merge|revision|diff","\\b(?:GitCommand|git\\s+(?:status|log|diff|commit|merge)|RepositoryBuilder|RevCommit|DiffFormatter)"),
    concept("database migration","migration|schema|upgrade database","\\b(?:ALTER\\s+TABLE|CREATE\\s+TABLE|Migration\\s*\\(|onUpgrade\\s*\\(|PRAGMA\\s+user_version)"),
    concept("resource management","memory|battery|cpu|storage|resource|performance","\\b(?:MemoryInfo|BatteryManager|Runtime\\.getRuntime|usableSpace|availableProcessors|PerformanceTrace)"),
)
internal data class SemanticFunctionalHit(val path:String,val score:Double,val concepts:List<String>,val evidenceLines:List<Int>)
internal class FunctionalCodeIndex(files:Map<String,String>){
    private data class Row(val path:String,val features:DoubleArray,val evidence:Map<Int,List<Int>>)
    private val rows:List<Row> = files.toSortedMap().entries.take(300).mapNotNull{(path,raw)->
        val features=DoubleArray(codeConcepts.size)
        val evidence=linkedMapOf<Int,List<Int>>()
        val lines=raw.take(80000).lineSequence().take(2500).toList()
        codeConcepts.forEachIndexed{i,c->
            val found=lines.asSequence().mapIndexedNotNull{n,line->if(c.source.containsMatchIn(line))n+1 else null}.take(8).toList()
            if(found.isNotEmpty()){features[i]=1.0+ln(found.size.toDouble());evidence[i]=found}
        }
        if(evidence.isEmpty())null else Row(path,features,evidence)
    }
    private val idf=DoubleArray(codeConcepts.size){i->1.0+ln((rows.size+1.0)/(rows.count{it.features[i]>0}+1.0))}
    fun search(query:String):List<SemanticFunctionalHit>{
        require(query.length<=1000)
        val weights=DoubleArray(codeConcepts.size){i->if(codeConcepts[i].query.containsMatchIn(query))idf[i] else 0.0}
        val queryNorm=sqrt(weights.sumOf{it*it})
        if(queryNorm==0.0)return emptyList()
        return rows.mapNotNull{r->
            var dot=0.0;var norm=0.0
            val concepts=mutableListOf<String>();val evidence=linkedSetOf<Int>()
            weights.indices.forEach{i->
                val actual=r.features[i]*idf[i]
                norm+=actual*actual;dot+=weights[i]*actual
                if(weights[i]>0 && actual>0){concepts+=codeConcepts[i].name;evidence+=r.evidence[i].orEmpty()}
            }
            if(dot==0.0 || norm==0.0)null else SemanticFunctionalHit(r.path,dot/(queryNorm*sqrt(norm)),concepts,evidence.sorted().take(12))
        }.sortedWith(compareByDescending<SemanticFunctionalHit>{it.score}.thenBy{it.path}).take(50)
    }
    val indexedCount get()=rows.size
}
