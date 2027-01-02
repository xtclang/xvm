package org.xtclang.idea.lsp

import com.intellij.openapi.project.Project
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.util.concurrent.CompletableFuture

class CompilerImportServiceTest {
    private val project = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Project::class.java)) { _, _, _ -> null } as Project

    @Test
    fun `an import keeps the server in use until it ends, and fails with the reason when the server stops`() {
        val imports = CompilerImportService(project)
        val (answered, waiting) = List(2) { CompletableFuture<String>().also(imports::started) }
        answered.complete("a model")
        assertThat(imports.active).isTrue()
        imports.endAll("The server stopped")
        assertThat(imports.active).isFalse()
        assertThat(answered).isCompletedWithValue("a model")
        assertThatThrownBy(waiting::join).hasRootCauseMessage("The server stopped")
    }
}
