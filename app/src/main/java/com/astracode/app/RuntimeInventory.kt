package com.astracode.app

private val managedPackages = linkedMapOf("openjdk-17" to "Java 17","openjdk-21" to "Java 21","gradle" to "Gradle",
    "nodejs-lts" to "Node.js / npm","python" to "Python","flutter" to "Flutter / Dart","android-tools" to "ADB",
    "git" to "Git","openssh" to "OpenSSH")

/** Local package metadata and binary-presence inspection; never launches a runtime or updates packages. */
internal fun runtimeInventoryScript(): String = """
for package in ${managedPackages.keys.joinToString(" ")}; do
    result=""
    if command -v dpkg-query >/dev/null 2>&1; then
        result=${'$'}(dpkg-query -W -f='${'$'}{db:Status-Abbrev}|${'$'}{Version}' "${'$'}package" 2>/dev/null || true)
    fi
    case "${'$'}result" in
        "ii |"*) printf 'ASTRA_PACKAGE:%s:%s\n' "${'$'}package" "${'$'}{result#*|}" ;;
        *) printf 'ASTRA_PACKAGE:%s:unknown\n' "${'$'}package" ;;
    esac
done
for tool in java javac gradle node npm python flutter dart adb git ssh aapt2; do
    if command -v "${'$'}tool" >/dev/null 2>&1; then printf 'ASTRA_BINARY:%s\n' "${'$'}tool"; fi
done
if [ -n "${'$'}ANDROID_HOME" ] && [ -f "${'$'}ANDROID_HOME/platforms/android-36/android.jar" ]; then printf 'ASTRA_SDK36:yes\n'; fi
if [ -f "${'$'}HOME/.astra-jdk" ]; then
    IFS= read -r selected < "${'$'}HOME/.astra-jdk" || true
    case "${'$'}selected" in
      17|21) if [ -x "${'$'}PREFIX/lib/jvm/java-${'$'}selected-openjdk/bin/javac" ]; then printf 'ASTRA_JDK:%s\n' "${'$'}selected"; fi ;;
    esac
fi
""".trimIndent()

internal fun runtimeInventoryReport(output: String): String = buildString {
    val versions = mutableMapOf<String,String>()
    val allowedVersion = Regex("[A-Za-z0-9.+:~_-]{1,100}")
    val tools = setOf("java","javac","gradle","node","npm","python","flutter","dart","adb","git","ssh","aapt2")
    val present = mutableSetOf<String>()
    var sdk = false
    var jdk: String? = null
    output.lineSequence().forEach { line ->
        if (line.startsWith("ASTRA_PACKAGE:")) {
            val name = line.removePrefix("ASTRA_PACKAGE:").substringBefore(':')
            val version = line.removePrefix("ASTRA_PACKAGE:").substringAfter(':',"")
            if (name in managedPackages && allowedVersion.matches(version)) versions[name] = version
        }
        if (line.startsWith("ASTRA_BINARY:")) line.removePrefix("ASTRA_BINARY:").takeIf { it in tools }?.let { present += it }
        if (line == "ASTRA_SDK36:yes") sdk = true
        if (line == "ASTRA_JDK:17" || line == "ASTRA_JDK:21") jdk = line.substringAfter(':')
    }
    appendLine("Local runtime inventory · observed package metadata and PATH availability only; not a compiler or build test.")
    managedPackages.forEach { (id,name) ->
        appendLine("$name · " + versions[id]?.takeUnless { it == "unknown" }?.let { "package $it" }.orEmpty().ifBlank { "package not confirmed" })
    }
    appendLine("Commands visible: " + present.sorted().joinToString().ifBlank { "none confirmed" })
    appendLine("Android SDK36 android.jar: " + if (sdk) "found" else "not confirmed")
    appendLine("Saved installed JDK selection: " + (jdk ?: "default or unavailable"))
}

internal fun selectInstalledJdkScript(version: Int): String {
    require(version == 17 || version == 21)
    return """
set -eu
candidate="${'$'}PREFIX/lib/jvm/java-$version-openjdk/bin/javac"
test -x "${'$'}candidate"
observed=${'$'}("${'$'}candidate" -version 2>&1)
case "${'$'}observed" in "javac $version"|"javac $version."*) ;; *) exit 1 ;; esac
temp=${'$'}(mktemp "${'$'}HOME/.astra-jdk.XXXXXXXX")
trap 'rm -f -- "${'$'}temp"' EXIT
printf '%s\n' '$version' >"${'$'}temp"
mv -f -- "${'$'}temp" "${'$'}HOME/.astra-jdk"
_astra_project_env
"${'$'}JAVA_HOME/bin/javac" -version
""".trimIndent()
}
