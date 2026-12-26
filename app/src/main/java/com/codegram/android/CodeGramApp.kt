package com.codegram.android

import android.app.Application
import com.codegram.android.data.CodeGramDatabase
import com.codegram.android.data.SettingsStore
import com.codegram.android.pty.StdioAgentBridge
import com.codegram.android.runtime.AgentInstaller
import com.codegram.android.runtime.BaseLinuxInstaller
import com.codegram.android.runtime.PRootLauncher
import com.codegram.android.runtime.SoftRepairManager

class CodeGramApp : Application() {
    lateinit var database: CodeGramDatabase
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var prootLauncher: PRootLauncher
        private set
    lateinit var baseLinuxInstaller: BaseLinuxInstaller
        private set
    lateinit var agentInstaller: AgentInstaller
        private set
    lateinit var softRepairManager: SoftRepairManager
        private set
    lateinit var stdioAgentBridge: StdioAgentBridge
        private set

    override fun onCreate() {
        super.onCreate()
        database = CodeGramDatabase(this)
        settings = SettingsStore(this)
        prootLauncher = PRootLauncher(this)
        baseLinuxInstaller = BaseLinuxInstaller(prootLauncher)
        agentInstaller = AgentInstaller(prootLauncher)
        softRepairManager = SoftRepairManager(prootLauncher)
        stdioAgentBridge = StdioAgentBridge(prootLauncher)
    }
}
