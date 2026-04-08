package com.example.ideaai.acp.settings

import com.example.ideaai.acp.model.AcpRunnerProfile
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.XmlSerializerUtil

@State(name = "AcpSettingsState", storages = [Storage("acp-plugin.xml")])
@Service(Service.Level.APP)
class AcpSettingsState : PersistentStateComponent<AcpSettingsState> {
    var activeProfileName: String = "Default"
    var profiles: MutableList<AcpRunnerProfile> = mutableListOf(AcpRunnerProfile())

    override fun getState(): AcpSettingsState = this

    override fun loadState(state: AcpSettingsState) {
        XmlSerializerUtil.copyBean(state, this)
        if (profiles.isEmpty()) {
            profiles = mutableListOf(AcpRunnerProfile())
            activeProfileName = "Default"
        }
    }

    fun getActiveProfile(): AcpRunnerProfile {
        return profiles.firstOrNull { it.name == activeProfileName } ?: profiles.first().also {
            activeProfileName = it.name
        }
    }

    companion object {
        fun getInstance(): AcpSettingsState =
            ApplicationManager.getApplication().getService(AcpSettingsState::class.java)
    }
}
