package io.github.jalam1001.lsb.api

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every address the code answers is on the GET / list and page, so the list cannot fall behind again (it did in v0.3.2). */
class ApiDocsTest {
    private fun root(): File {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "settings.gradle.kts").isFile) d = d.parentFile
        return d ?: error("repository root not found")
    }

    private fun routesInCode(): Set<String> {
        val r = root()
        val files = listOf(File(r, "api/src/main/kotlin"), File(r, "app/android/src/main/kotlin")).flatMap { it.walkTopDown().filter { f -> f.extension == "kt" }.toList() }
        val out = HashSet<String>()
        val eq = Regex("""path == "([^"]+)" && method == "([A-Z]+)"""")
        val starts = Regex("""path\.startsWith\("([^"]+)"\) && method == "([A-Z]+)"""")
        files.forEach { f ->
            val t = f.readText()
            eq.findAll(t).forEach { out += "${it.groupValues[2]} ${it.groupValues[1]}" }
            starts.findAll(t).forEach { out += "${it.groupValues[2]} ${it.groupValues[1].trimEnd('/')}/{id}" }
        }
        return out
    }

    @Test fun everyAddressInTheCodeIsListed() {
        val listed = ApiDocs.endpoints.map { "${it.method} ${it.path}" }.toSet()
        val code = routesInCode()
        assertTrue(code.size > 40, "found only ${code.size} routes in the code: $code")
        assertEquals(emptySet(), code - listed, "addresses the code answers that ApiDocs does not list")
        assertEquals(emptySet(), listed - code, "addresses ApiDocs lists that the code does not answer")
    }

    @Test fun thePageShowsEveryPublicAddressAndTheFacts() {
        val html = ApiDocs.page(listOf("Version" to "0.3.3", "Access token" to "Not needed"))
        ApiDocs.endpoints.filter { !it.internal }.forEach { assertTrue(it.path.replace("{", "{") in html, "${it.path} is missing from the page") }
        assertTrue("Local Second Brain is running" in html && "Not needed" in html && "Termux" in html)
        ApiDocs.endpoints.filter { it.internal }.forEach { assertTrue(">${it.path}<" !in html, "${it.path} is internal and should not be on the page") }
        assertEquals(ApiDocs.endpoints.count { !it.internal }, ApiDocs.lines().size)
    }
}
