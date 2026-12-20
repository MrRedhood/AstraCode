import java.security.MessageDigest
import java.nio.file.Files
plugins { id("com.android.library") }

// Use only the terminal libraries. Do not run the upstream application build or access
// its service, settings or data. Pin the exact source of Termux v0.118.3.
val revision = "5b657c6adf4304e5198951ce815fe0205dcac29c"
val upstream = File(gradle.gradleUserHomeDir, "astracode/termux-pty1-$revision")
if (!File(upstream, ".ready").exists()) {
    check(!gradle.startParameter.isOffline) { "Prepare the Termux source once before building offline" }
    upstream.parentFile.mkdirs()
    val checkout = Files.createTempDirectory(upstream.parentFile.toPath(), "termux-").toFile()
    fun git(vararg args: String) {
        check(ProcessBuilder(listOf("git", "-C", checkout.absolutePath) + args)
            .inheritIO().start().waitFor() == 0) { "Could not prepare the pinned Termux libraries" }
    }
    git("init", "-q")
    git("fetch", "-q", "--depth=1", "https://github.com/termux/termux-app.git", revision)
    git("checkout", "-q", revision, "--", "terminal-view/src/main", "terminal-emulator/src/main", "LICENSE.md")
    // Use Android's public PTY descriptor ownership API on modern target SDKs.
    val session = File(checkout,"terminal-emulator/src/main/java/com/termux/terminal/TerminalSession.java")
    val code = session.readText()
    val start = code.indexOf("    private static FileDescriptor wrapFileDescriptor(")
    val end = code.indexOf("    @SuppressLint", start)
    check(start >= 0 && end > start && "JNI.close(mTerminalFileDescriptor);" in code)
    session.writeText(code.replaceRange(start, end, """
        private android.os.ParcelFileDescriptor owner;
        private FileDescriptor wrapFileDescriptor(int fd, TerminalSessionClient client) {
            owner = android.os.ParcelFileDescriptor.adoptFd(fd);
            return owner.getFileDescriptor();
        }
    """.trimIndent() + "\n").replace("JNI.close(mTerminalFileDescriptor);",
        "try { owner.close(); } catch (IOException ignored) { }"))
    File(checkout, ".ready").writeText(revision)
    if (!checkout.renameTo(upstream)) {
        check(File(upstream, ".ready").exists())
        checkout.deleteRecursively()
    }
}
android {
    namespace = "com.termux.view"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    sourceSets.getByName("main") {
        java.srcDirs(File(upstream, "terminal-view/src/main/java"), File(upstream, "terminal-emulator/src/main/java"))
        res.srcDir(File(upstream, "terminal-view/src/main/res"))
    }
    externalNativeBuild {
        ndkBuild { path = File(upstream, "terminal-emulator/src/main/jni/Android.mk") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies { implementation("androidx.annotation:annotation:1.9.1") }

val bundleScript = file("bootstrap.py")
val shellCache = File(gradle.gradleUserHomeDir, "astracode/shell")
val withPackages = providers.gradleProperty("astraOnlinePackages").orElse(providers.gradleProperty("astraDeveloper")).orNull == "true"
val bundleHash = MessageDigest.getInstance("SHA-256")
    .digest(bundleScript.readBytes() + file("install.bash").readBytes() + withPackages.toString().toByteArray()).joinToString("") { "%02x".format(it) }
val bundleRoot = File(shellCache, bundleHash)
if (!bundleRoot.isDirectory) {
    check(ProcessBuilder("python3", bundleScript.absolutePath, shellCache.absolutePath,
        gradle.startParameter.isOffline.toString(), withPackages.toString(), bundleHash).inheritIO().start().waitFor() == 0)
}
android.sourceSets.getByName("main") {
    jniLibs.srcDir(File(bundleRoot, "libs"))
    assets.srcDir(File(bundleRoot, "assets"))
}
