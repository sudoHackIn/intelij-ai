package com.example.ideaai.acp.tooling

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffDialogHints
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Service(Service.Level.PROJECT)
class AcpToolActionService(
    private val project: Project,
) {
    private data class WriteDiffAction(
        val path: String,
        val before: String,
        val after: String,
    )

    private val writeDiffActions = ConcurrentHashMap<String, WriteDiffAction>()

    fun registerWriteDiff(path: String, before: String, after: String): String {
        val id = UUID.randomUUID().toString()
        writeDiffActions[id] = WriteDiffAction(path = path, before = before, after = after)
        return id
    }

    fun registerUnifiedWriteDiff(path: String, unifiedDiff: String): String {
        val (before, after) = extractBeforeAfterFromUnifiedDiff(unifiedDiff)
        return registerWriteDiff(path = path, before = before, after = after)
    }

    fun openWriteDiff(actionId: String): Boolean {
        val action = writeDiffActions[actionId] ?: return false
        ApplicationManager.getApplication().invokeLater {
            val factory = DiffContentFactory.getInstance()
            val request = SimpleDiffRequest(
                "ACP Write Preview: ${action.path}",
                factory.create(project, action.before),
                factory.create(project, action.after),
                "Current",
                "Proposed",
            )
            DiffManager.getInstance().showDiff(project, request, DiffDialogHints.MODAL)
        }
        return true
    }

    private fun extractBeforeAfterFromUnifiedDiff(unifiedDiff: String): Pair<String, String> {
        val before = mutableListOf<String>()
        val after = mutableListOf<String>()
        var insideHunk = false

        unifiedDiff.lineSequence().forEach { line ->
            when {
                line.startsWith("@@") -> {
                    insideHunk = true
                    before += line
                    after += line
                }
                !insideHunk -> Unit
                line.startsWith("+") && !line.startsWith("+++") -> {
                    after += line.removePrefix("+")
                }
                line.startsWith("-") && !line.startsWith("---") -> {
                    before += line.removePrefix("-")
                }
                else -> {
                    val normalized = when {
                        line.startsWith(" ") -> line.removePrefix(" ")
                        else -> line
                    }
                    before += normalized
                    after += normalized
                }
            }
        }

        if (before.isEmpty() && after.isEmpty()) {
            return "" to unifiedDiff
        }
        return before.joinToString("\n") to after.joinToString("\n")
    }
}
