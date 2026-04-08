package com.example.ideaai.acp.model

data class AcpRunnerProfile(
    var name: String = "Default",
    var command: String = "",
    var args: String = "--acp",
    var timeoutSeconds: Int = 120,
    var enabled: Boolean = true,
    var debugToolEvents: Boolean = false,
)
