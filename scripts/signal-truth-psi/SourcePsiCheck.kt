package org.michimusic.signaltruth.verification

import com.intellij.openapi.util.Disposer
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.cli.common.CLIConfigurationKeys
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.psi.KtPsiFactory
import java.io.File

/** Parse actual changed Kotlin source files without loading Android/Compose dependencies. */
fun main(args: Array<String>) {
    require(args.isNotEmpty()) { "Use: SourcePsiCheck <files ...>" }
    val disposable = Disposer.newDisposable()
    try {
        val config = CompilerConfiguration().apply {
            put(CLIConfigurationKeys.MESSAGE_COLLECTOR_KEY, MessageCollector.NONE)
        }
        val environment = KotlinCoreEnvironment.createForProduction(disposable, config,
            EnvironmentConfigFiles.JVM_CONFIG_FILES)
        val factory = KtPsiFactory(environment.project)
        val failures = mutableListOf<String>()
        args.forEach { name ->
            val file = File(name)
            require(file.isFile && file.extension == "kt") { "Missing Kotlin source: $name" }
            val psi = factory.createFile(file.name, file.readText())
            val errors = PsiTreeUtil.findChildrenOfType(psi, PsiErrorElement::class.java)
            errors.forEach { failures.add("${file.path}: ${it.errorDescription}") }
        }
        failures.forEach(::println)
        check(failures.isEmpty()) { "KOTLIN_PSI_PARSE=FAIL (${failures.size} syntax errors)" }
        println("KOTLIN_PSI_PARSE=${args.size}/${args.size}_PASS")
    } finally { Disposer.dispose(disposable) }
}
