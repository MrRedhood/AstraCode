package com.astracode.connectors

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import org.eclipse.jgit.transport.HttpTransport
import org.eclipse.jgit.transport.http.HttpConnection
import org.eclipse.jgit.transport.http.HttpConnectionFactory
import org.eclipse.jgit.transport.http.JDKHttpConnectionFactory

/** Exercise JGit's actual Basic challenge and pack negotiation, without account secrets or external I/O. */
class TokenCloneTest {
    @Test fun authenticatedFetchUsesCredentialsWithoutPersistingThem() {
        val root = Files.createTempDirectory("token-fetch").toFile()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val original = HttpTransport.getConnectionFactory()
        val token = "test-only-" + java.util.UUID.randomUUID()
        val expected = "Basic " + Base64.getEncoder().encodeToString("x-access-token:$token".toByteArray())
        val requests = AtomicInteger()
        try {
            val repo = root.resolve("repo").apply { mkdir() }
            val git = WorkspaceGit(repo)
            git.initialize()
            repo.resolve("Test.kt").writeText("object Test")
            git.stage("Test.kt")
            git.commit(git.summary(),"Test","test@example.com","First")
            server.createContext("/") { http ->
                try {
                    if (http.requestHeaders.getFirst("Authorization") != expected) {
                        http.responseHeaders.set("WWW-Authenticate","Basic realm=\"fixture\"")
                        http.sendResponseHeaders(401,-1)
                        return@createContext
                    }
                    requests.incrementAndGet()
                    val cgi = ProcessBuilder("git","http-backend")
                    val input = http.requestBody.readBytes()
                    cgi.environment().apply {
                        put("GIT_PROJECT_ROOT",root.absolutePath)
                        put("GIT_HTTP_EXPORT_ALL","1")
                        put("PATH_INFO","/repo/.git/" + http.requestURI.path.removePrefix("/owner/repo.git/"))
                        put("QUERY_STRING",http.requestURI.rawQuery.orEmpty())
                        put("REQUEST_METHOD",http.requestMethod)
                        put("CONTENT_TYPE",http.requestHeaders.getFirst("Content-Type").orEmpty())
                        put("CONTENT_LENGTH",input.size.toString())
                        put("HTTP_CONTENT_ENCODING",http.requestHeaders.getFirst("Content-Encoding").orEmpty())
                    }
                    val child = cgi.start()
                    child.outputStream.use { it.write(input) }
                    val response = child.inputStream.readBytes().toString(Charsets.ISO_8859_1)
                    check(child.waitFor() == 0)
                    val headers = response.substringBefore("\r\n\r\n")
                    headers.lines().filter { ": " in it }.forEach {
                        http.responseHeaders.add(it.substringBefore(": "),it.substringAfter(": "))
                    }
                    val body = response.substringAfter("\r\n\r\n").toByteArray(Charsets.ISO_8859_1)
                    http.sendResponseHeaders(200,body.size.toLong())
                    http.responseBody.write(body)
                } finally { http.close() }
            }
            server.start()
            HttpTransport.setConnectionFactory(object : HttpConnectionFactory {
                override fun create(url: URL): HttpConnection = create(url,Proxy.NO_PROXY)
                override fun create(url: URL, proxy: Proxy?): HttpConnection {
                    require(url.protocol == "https" && url.host == "github.com" && url.path.startsWith("/owner/repo.git/"))
                    val local = URL("http", "127.0.0.1",server.address.port,url.file)
                    return JDKHttpConnectionFactory().create(local,Proxy.NO_PROXY)
                }
            })
            val target = root.resolve("cloned").apply { mkdir() }
            ProjectClone.github("owner/repo",target,token)
            assertEquals("object Test",target.resolve("Test.kt").readText())
            assertTrue(requests.get() >= 2)
            assertFalse(token in target.resolve(".git/config").readText())
            assertEquals("https://github.com/owner/repo.git",ProjectClone.origin(target))
        } finally {
            HttpTransport.setConnectionFactory(original)
            server.stop(0)
            root.deleteRecursively()
        }
    }
}
