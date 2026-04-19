package com.example.ideaai.acp.mcp

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.extensions.PluginId

object AcpMcpAvailability {
    private const val MCP_PLUGIN_ID = "com.intellij.mcpServer"
    private const val MIN_MCP_BASELINE = 252 // 2025.2

    fun isMcpAvailable(): Boolean {
        val pluginInstalled = PluginManagerCore.isPluginInstalled(PluginId.getId(MCP_PLUGIN_ID))
        val baseline = ApplicationInfo.getInstance().build.baselineVersion
        return pluginInstalled && baseline >= MIN_MCP_BASELINE
    }

    fun statusText(): String {
        val baseline = ApplicationInfo.getInstance().build.baselineVersion
        val pluginInstalled = PluginManagerCore.isPluginInstalled(PluginId.getId(MCP_PLUGIN_ID))
        return when {
            baseline < MIN_MCP_BASELINE ->
                "MCP integration is unavailable on this IDE build ($baseline). Requires 2025.2+."
            !pluginInstalled ->
                "MCP Server plugin is not installed/enabled in this IDE runtime."
            else ->
                "MCP integration is available."
        }
    }
}
